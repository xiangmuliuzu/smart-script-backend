package com.smartscript.platform.content.service.impl;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import com.ruoyi.framework.storage.ProfileStorageService;
import com.smartscript.platform.content.domain.AiChannel;
import com.smartscript.platform.content.dto.AppUploadResult;
import com.smartscript.platform.content.exception.AiServiceUnavailableException;
import com.smartscript.platform.content.service.IAiChannelService;
import com.smartscript.platform.content.service.AppContentFileUploadService;
import com.smartscript.platform.content.service.ImageGenerationClient;

/**
 * AI 生图服务（E 模块）：把方舟 Seedream 生图收敛到服务端。
 *
 * 渠道来自 sys_ai_channel 中 channel_type=image 的启用渠道（管理端维护，密钥不出后端）；
 * 生成结果先落 /profile 存储转存为永久相对地址再下发——方舟直链只有 24h 时效，
 * 直发给客户端会把过期链接写进蓝本 JSON。
 *
 * 参考图（图生图）接受三种写法，统一归一化后透传方舟：
 *   http(s):// 直链原样；data:image 原样；/profile/... 读本机或 MinIO 存储转 data URL
 *   （App 端手里只有转存后的相对地址，让它自己拼绝对 URL 再给方舟是不可达的内网）。
 */
@Service
public class AiImageService
{
    private static final Logger log = LoggerFactory.getLogger(AiImageService.class);

    /** 单次最多带几张参考图（方舟 seedream 参考上限内，防滥用） */
    private static final int MAX_REFS = 4;

    private static final int MAX_PROMPT_CHARS = 20000;

    private final IAiChannelService channelService;

    private final ImageGenerationClient client;

    private final AppContentFileUploadService uploads;

    private final ProfileStorageService storage;

    public AiImageService(IAiChannelService channelService, ImageGenerationClient client,
            AppContentFileUploadService uploads, ProfileStorageService storage)
    {
        this.channelService = channelService;
        this.client = client;
        this.uploads = uploads;
        this.storage = storage;
    }

    /**
     * 生成一张图并转存。
     *
     * @param prompt         正向提示词（必填，前端已完成模板渲染）
     * @param negativePrompt 负向提示词（可空）
     * @param size           尺寸（可空，默认 2K；方舟支持 2K/4K 档位或 宽x高）
     * @param refs           参考图（可空）
     * @param model          指定模型（可空，默认取渠道 defaultModel）
     * @param channelId      指定渠道（可空，默认第一个有密钥的启用生图渠道）
     * @return {url=/profile/... 永久相对地址, arkUrl=方舟直链(24h), model=实际模型}
     */
    public Map<String, Object> generate(String prompt, String negativePrompt, String size,
            List<String> refs, String model, Long channelId)
    {
        if (prompt == null || prompt.isBlank())
        {
            throw new IllegalArgumentException("提示词不能为空");
        }
        if (prompt.length() > MAX_PROMPT_CHARS)
        {
            throw new IllegalArgumentException("提示词过长（上限 " + MAX_PROMPT_CHARS + " 字）");
        }
        List<String> normalizedRefs = normalizeRefs(refs);
        AiChannel channel = resolveImageChannel(channelId, model);
        String useModel = model != null && !model.isBlank() ? model.trim() : channel.getDefaultModel();
        if (useModel == null || useModel.isBlank())
        {
            throw new AiServiceUnavailableException("生图渠道未配置默认模型，请在管理端渠道中设置");
        }
        String arkUrl = client.generate(channel.getBaseUrl(), channel.getApiKey(), useModel, prompt,
                size == null || size.isBlank() ? "2K" : size, negativePrompt, normalizedRefs);
        byte[] bytes = client.download(arkUrl);
        String storedUrl = persist(bytes);
        log.info("ai image generated channel={} model={} bytes={}", channel.getChannelId(), useModel, bytes.length);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("url", storedUrl);
        result.put("arkUrl", arkUrl);
        result.put("model", useModel);
        return result;
    }

    /** 有启用且有密钥的生图渠道；指定 channelId 时校验用途与状态。 */
    private AiChannel resolveImageChannel(Long channelId, String model)
    {
        List<AiChannel> candidates = channelService.selectEnabledChannelList(AiChannel.TYPE_IMAGE);
        if (candidates.isEmpty())
        {
            throw new AiServiceUnavailableException("生图服务尚未配置，请在管理端添加生图渠道");
        }
        AiChannel picked = null;
        if (channelId != null)
        {
            picked = candidates.stream()
                    .filter(c -> channelId.equals(c.getChannelId()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("生图渠道不存在或已停用"));
        }
        else if (model != null && !model.isBlank())
        {
            String target = model.trim();
            picked = candidates.stream()
                    .filter(c -> c.getModels() != null && List.of(c.getModels().split(",")).contains(target))
                    .findFirst()
                    .orElse(null);
        }
        if (picked == null)
        {
            picked = candidates.stream()
                    .filter(c -> c.getApiKey() != null && !c.getApiKey().isBlank())
                    .findFirst()
                    .orElse(null);
        }
        if (picked == null || picked.getApiKey() == null || picked.getApiKey().isBlank())
        {
            throw new AiServiceUnavailableException("生图渠道未配置密钥，请在管理端渠道中填写");
        }
        if (picked.getBaseUrl() == null || picked.getBaseUrl().isBlank())
        {
            throw new AiServiceUnavailableException("生图渠道未配置接口地址，请在管理端渠道中填写");
        }
        return picked;
    }

    private List<String> normalizeRefs(List<String> refs)
    {
        if (refs == null || refs.isEmpty())
        {
            return List.of();
        }
        if (refs.size() > MAX_REFS)
        {
            throw new IllegalArgumentException("参考图最多 " + MAX_REFS + " 张");
        }
        List<String> out = new ArrayList<>();
        for (String ref : refs)
        {
            if (ref == null || ref.isBlank())
            {
                continue;
            }
            String text = ref.trim();
            if (text.startsWith("http://") || text.startsWith("https://") || text.startsWith("data:image"))
            {
                out.add(text);
                continue;
            }
            if (text.startsWith("/profile/"))
            {
                out.add(toDataUrl(text));
                continue;
            }
            throw new IllegalArgumentException("参考图地址格式不支持");
        }
        return out;
    }

    /** /profile 相对地址 → data:image base64（方舟只认公网直链或 data URL）。 */
    private String toDataUrl(String profileUrl)
    {
        final byte[] bytes;
        try
        {
            bytes = storage.readBytes(profileUrl);
        }
        catch (IOException e)
        {
            throw new AiServiceUnavailableException("参考图读取失败，请重新生成后再试");
        }
        String mime = profileUrl.endsWith(".png") ? "image/png"
                : profileUrl.endsWith(".webp") ? "image/webp"
                : profileUrl.endsWith(".gif") ? "image/gif" : "image/jpeg";
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
    }

    /** 结果图转存 /profile（type=cover 图片白名单），返回相对地址。 */
    private String persist(byte[] bytes)
    {
        AppUploadResult uploaded;
        try
        {
            uploaded = uploads.upload(new BytesMultipartFile(bytes, "ai-image.png"), "cover");
        }
        catch (Exception e)
        {
            throw new AiServiceUnavailableException("生图结果保存失败，请稍后重试");
        }
        return uploaded.getUrl();
    }

    /** 内存图片包装成 MultipartFile，复用 App 上传链路的校验/命名/MinIO 同步。 */
    private static final class BytesMultipartFile implements MultipartFile
    {
        private final byte[] bytes;

        private final String name;

        BytesMultipartFile(byte[] bytes, String name)
        {
            this.bytes = bytes;
            this.name = name;
        }

        @Override
        public String getName()
        {
            return "file";
        }

        @Override
        public String getOriginalFilename()
        {
            return name;
        }

        @Override
        public String getContentType()
        {
            return "image/png";
        }

        @Override
        public boolean isEmpty()
        {
            return bytes.length == 0;
        }

        @Override
        public long getSize()
        {
            return bytes.length;
        }

        @Override
        public byte[] getBytes()
        {
            return bytes;
        }

        @Override
        public InputStream getInputStream()
        {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public void transferTo(File dest) throws IOException
        {
            java.nio.file.Files.write(dest.toPath(), bytes);
        }
    }
}
