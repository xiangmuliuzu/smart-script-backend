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
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import com.ruoyi.framework.storage.ProfileStorageService;
import com.smartscript.platform.content.domain.AiChannel;
import com.smartscript.platform.content.dto.AppUploadResult;
import com.smartscript.platform.content.exception.AiQuotaInsufficientException;
import com.smartscript.platform.content.exception.AiServiceUnavailableException;
import com.smartscript.platform.content.service.IAiChannelService;
import com.smartscript.platform.content.service.AppContentFileUploadService;
import com.smartscript.platform.content.service.ImageGenerationClient;
import com.smartscript.platform.identity.IdentityProvider;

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
 *
 * 积分消耗：每张图固定扣 50 积分，生图成功转存后才扣（与 AI 写作"成功才扣积分"一致），
 * 调用前只做余额预校验；扣减走 sys_points_account 乐观锁 UPDATE + sys_points_record 流水。
 */
@Service
public class AiImageService
{
    private static final Logger log = LoggerFactory.getLogger(AiImageService.class);

    /** 单次最多带几张参考图（方舟 seedream 参考上限内，防滥用） */
    private static final int MAX_REFS = 4;

    private static final int MAX_PROMPT_CHARS = 20000;

    /** 每张生成图固定消耗的积分数 */
    private static final int POINTS_PER_IMAGE = 50;

    /** 字面尺寸写法（1728x2304）；档位（2K/4K）不参与尺寸回落判断。 */
    private static final Pattern LITERAL_SIZE = Pattern.compile("(?i)\\d{3,5}x\\d{3,5}");

    /** 方舟对不支持尺寸的报错措辞没有错误码可依赖，只能按文案识别。 */
    private static final Pattern SIZE_REJECTION = Pattern.compile(
            "(?i)size|resolution|pixel|分辨率|尺寸|参数|support|invalid|not supported");

    /** 已确认不接受字面尺寸的「渠道:模型」，命中后直接下发档位。 */
    private final Map<String, Boolean> sizeFallback = new ConcurrentHashMap<>();

    private final IAiChannelService channelService;

    private final ImageGenerationClient client;

    private final AppContentFileUploadService uploads;

    private final ProfileStorageService storage;

    private final IdentityProvider identityProvider;

    private final JdbcTemplate jdbcTemplate;

    public AiImageService(IAiChannelService channelService, ImageGenerationClient client,
            AppContentFileUploadService uploads, ProfileStorageService storage,
            IdentityProvider identityProvider, JdbcTemplate jdbcTemplate)
    {
        this.channelService = channelService;
        this.client = client;
        this.uploads = uploads;
        this.storage = storage;
        this.identityProvider = identityProvider;
        this.jdbcTemplate = jdbcTemplate;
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
     * @return {url=/profile/... 永久相对地址, arkUrl=方舟直链(24h), model=实际模型, pointsCost=50}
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
        Long userId = identityProvider.currentUserId();
        checkPoints(userId);
        List<String> normalizedRefs = normalizeRefs(refs);
        AiChannel channel = resolveImageChannel(channelId, model);
        String useModel = model != null && !model.isBlank() ? model.trim() : channel.getDefaultModel();
        if (useModel == null || useModel.isBlank())
        {
            throw new AiServiceUnavailableException("生图渠道未配置默认模型，请在管理端渠道中设置");
        }
        // 竖幅字面尺寸（1728x2304）是构图要求的一部分，但部分模型只认 2K/4K 档位。
        // 这里按「渠道+模型」记住一次拒绝，之后直接用档位，不再每张先打一次必然失败的请求。
        String literalSize = size == null || size.isBlank() ? "" : size.trim();
        String sizeKey = channel.getChannelId() + ":" + useModel;
        if (!isLiteralSize(literalSize) || sizeFallback.get(sizeKey) == null)
        {
            // 首选尺寸原样下发；失败仅在该错误像尺寸不支持时回落档位，其它错误直接抛出（未扣积分）。
            try
            {
                return persistAndCharge(channel, useModel, prompt, negativePrompt,
                        literalSize.isEmpty() ? "2K" : literalSize, normalizedRefs, userId);
            }
            catch (AiServiceUnavailableException e)
            {
                if (!isLiteralSize(literalSize) || !SIZE_REJECTION.matcher(String.valueOf(e.getMessage())).find())
                {
                    throw e;
                }
                sizeFallback.put(sizeKey, Boolean.TRUE);
                log.info("ai image channel {} model {} rejects literal size {}, fallback to 2K",
                        channel.getChannelId(), useModel, literalSize);
            }
        }
        return persistAndCharge(channel, useModel, prompt, negativePrompt, "2K", normalizedRefs, userId);
    }

    /** 一次生图的收尾：调方舟、下载转存、扣积分、返回结果。 */
    private Map<String, Object> persistAndCharge(AiChannel channel, String useModel, String prompt,
            String negativePrompt, String size, List<String> refs, Long userId)
    {
        String arkUrl = client.generate(channel.getBaseUrl(), channel.getApiKey(), useModel, prompt,
                size, negativePrompt, refs);
        byte[] bytes = client.download(arkUrl);
        String storedUrl = persist(bytes);
        int pointsCost = consumePoints(userId);
        log.info("ai image generated channel={} model={} bytes={} userId={} points={}",
                channel.getChannelId(), useModel, bytes.length, userId, pointsCost);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("url", storedUrl);
        result.put("arkUrl", arkUrl);
        result.put("model", useModel);
        result.put("pointsCost", pointsCost);
        return result;
    }

    /** 字面宽高（宽x高）才算「可能不被渠道支持」，档位写法不参与回落。 */
    private static boolean isLiteralSize(String value)
    {
        return value != null && LITERAL_SIZE.matcher(value).matches();
    }

    /**
     * 生图前余额预校验：sys_points_account.balance 不足一张图的费用即抛
     * {@link AiQuotaInsufficientException}（由控制器收敛为 400 + 积分文案）。
     */
    private void checkPoints(Long userId)
    {
        Integer balance = null;
        try
        {
            balance = jdbcTemplate.queryForObject(
                    "SELECT balance FROM sys_points_account WHERE user_id = ?", Integer.class, userId);
        }
        catch (org.springframework.dao.EmptyResultDataAccessException e)
        {
            balance = null;
        }
        int b = balance == null ? 0 : balance;
        if (b < POINTS_PER_IMAGE)
        {
            throw new AiQuotaInsufficientException("积分不足，当前余额: " + b + " 积分，每张生成图需要 "
                    + POINTS_PER_IMAGE + " 积分，请先完成任务或观看广告获取积分");
        }
    }

    /**
     * 生图成功转存后扣减积分并写流水（与 AI 写作扣费同链路：change_type='SPEND'、source='AI'）。
     * 乐观锁 UPDATE 带 balance >= 费用条件，行数为 0 说明并发下已被扣空，抛积分不足；
     * 流水写失败不回滚扣减（主业务已完成），日志留痕便于对账。
     */
    private int consumePoints(Long userId)
    {
        int rows = jdbcTemplate.update(
                "UPDATE sys_points_account SET balance = balance - ?, total_spent = total_spent + ?, "
                        + "last_update_date = NOW() WHERE user_id = ? AND balance >= ?",
                POINTS_PER_IMAGE, POINTS_PER_IMAGE, userId, POINTS_PER_IMAGE);
        if (rows == 0)
        {
            throw new AiQuotaInsufficientException("积分不足，本次生图需要 " + POINTS_PER_IMAGE + " 积分");
        }
        Integer after = null;
        try
        {
            after = jdbcTemplate.queryForObject(
                    "SELECT balance FROM sys_points_account WHERE user_id = ?", Integer.class, userId);
        }
        catch (org.springframework.dao.EmptyResultDataAccessException e)
        {
            after = null;
        }
        try
        {
            jdbcTemplate.update(
                    "INSERT INTO sys_points_record (user_id, change_type, points, balance_after, "
                            + "source, related_id, remark, created_at) "
                            + "VALUES (?, 'SPEND', ?, ?, 'AI', NULL, ?, NOW())",
                    userId, POINTS_PER_IMAGE, after,
                    "AI生图消耗: " + POINTS_PER_IMAGE + " 积分");
        }
        catch (Exception e)
        {
            log.error("写生图积分流水失败 userId={}: {}", userId, e.getMessage());
        }
        return POINTS_PER_IMAGE;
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
