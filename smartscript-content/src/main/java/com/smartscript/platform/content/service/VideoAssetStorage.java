package com.smartscript.platform.content.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.ruoyi.framework.storage.ProfileStorageService;

/**
 * 成片转存：把上游返回的临时视频地址下载到本机 profile 并同步 MinIO。
 *
 * 百炼返回的 video_url 是 24 小时过期的签名地址，直接落库会在第二天全部失效；
 * 这里转存成 /profile/video/... 的稳定地址。下载/写入失败由调用方回退上游地址，
 * 不把一次转存失败算成生成失败。
 */
@Service
public class VideoAssetStorage
{
    private static final Logger log = LoggerFactory.getLogger(VideoAssetStorage.class);

    /** 单条成片大小上限（字节）：5-15 秒 720P 一般只有几 MB，超过说明拿到的不是成片。 */
    private static final long MAX_BYTES = 200L * 1024 * 1024;

    /** 创作者上传成片的单文件上限（字节）：500MB。 */
    private static final long MAX_UPLOAD_BYTES = 500L * 1024 * 1024;

    /** 创作者上传成片允许的容器格式。 */
    private static final Set<String> UPLOAD_EXTENSIONS = Set.of("mp4", "mov", "m4v", "webm", "avi");

    private final ProfileStorageService storage;

    private final RestTemplate restTemplate;

    // 两个构造函数，必须显式指定容器用哪个，否则 Spring 找不到无参构造直接启动失败。
    @Autowired
    public VideoAssetStorage(ProfileStorageService storage)
    {
        this(storage, defaultRestTemplate());
    }

    VideoAssetStorage(ProfileStorageService storage, RestTemplate restTemplate)
    {
        this.storage = storage;
        this.restTemplate = restTemplate;
    }

    /**
     * 下载并转存视频。
     *
     * @return 可直接下发给客户端的相对地址（/profile/video/...）
     * @throws IOException 下载失败、内容为空或超出上限
     */
    public String store(Long videoId, String sourceUrl) throws IOException
    {
        if (sourceUrl == null || sourceUrl.isBlank())
        {
            throw new IOException("source video url is empty");
        }
        String key = "video/" + LocalDate.now() + "/" + videoId + "-"
                + UUID.randomUUID().toString().replace("-", "") + ".mp4";
        Path target = storage.localPath(key);
        Files.createDirectories(target.getParent());
        Path temp = target.resolveSibling(target.getFileName() + ".part");
        try
        {
            restTemplate.execute(sourceUrl, HttpMethod.GET, null, response -> {
                try (InputStream in = response.getBody())
                {
                    Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
                }
                return null;
            });
            if (!Files.isRegularFile(temp) || Files.size(temp) == 0)
            {
                throw new IOException("downloaded video is empty");
            }
            if (Files.size(temp) > MAX_BYTES)
            {
                throw new IOException("downloaded video exceeds size limit");
            }
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
        catch (IOException e)
        {
            cleanup(temp);
            throw e;
        }
        catch (Exception e)
        {
            cleanup(temp);
            throw new IOException("download video failed: " + e.getClass().getSimpleName(), e);
        }
        try
        {
            storage.publishKey(key);
        }
        catch (IOException e)
        {
            // 本地已成片，/profile 仍可播放；只记一条告警，等对象存储恢复后由接口回源
            log.warn("成片同步 MinIO 失败 videoId={}：{}", videoId, e.getClass().getSimpleName());
        }
        return storage.urlOf(key);
    }

    /**
     * 保存创作者上传的成片。
     *
     * @return 可直接下发给客户端的相对地址（/profile/video/...）
     * @throws IOException 写入失败或内容为空
     * @throws IllegalArgumentException 格式不在白名单或超出大小上限
     */
    public String storeUpload(Long videoId, MultipartFile file) throws IOException
    {
        if (file == null || file.isEmpty())
        {
            throw new IllegalArgumentException("请选择要上传的视频文件");
        }
        String extension = extensionOf(file.getOriginalFilename());
        if (!UPLOAD_EXTENSIONS.contains(extension))
        {
            throw new IllegalArgumentException("只支持 mp4、mov、m4v、webm、avi 格式的视频");
        }
        if (file.getSize() > MAX_UPLOAD_BYTES)
        {
            throw new IllegalArgumentException("视频文件不能超过 500MB");
        }
        String key = "video/" + LocalDate.now() + "/" + videoId + "-"
                + UUID.randomUUID().toString().replace("-", "") + "." + extension;
        Path target = storage.localPath(key);
        Files.createDirectories(target.getParent());
        try (InputStream in = file.getInputStream())
        {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
        if (!Files.isRegularFile(target) || Files.size(target) == 0)
        {
            cleanup(target);
            throw new IOException("uploaded video is empty");
        }
        try
        {
            storage.publishKey(key);
        }
        catch (IOException e)
        {
            // 本地已成片，/profile 仍可播放；只记一条告警，等对象存储恢复后由接口回源
            log.warn("上传成片同步 MinIO 失败 videoId={}：{}", videoId, e.getClass().getSimpleName());
        }
        return storage.urlOf(key);
    }

    private static String extensionOf(String filename)
    {
        if (filename == null)
        {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1)
        {
            return "";
        }
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static void cleanup(Path temp)
    {
        try
        {
            Files.deleteIfExists(temp);
        }
        catch (IOException ignored)
        {
            // 临时文件清理失败不影响主流程
        }
    }

    private static RestTemplate defaultRestTemplate()
    {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10000);
        factory.setReadTimeout(120000);
        return new RestTemplate(factory);
    }
}
