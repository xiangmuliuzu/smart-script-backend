package com.smartscript.platform.content.controller.app;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.smartscript.platform.api.AppApiResponse;
import com.smartscript.platform.content.domain.SysAvatarPreset;
import com.smartscript.platform.content.service.IAppWorkCharacterService;

/**
 * 预置动漫头像库（公开只读）
 *
 * 路径：/api/v1/content/avatar-presets
 *   GET         启用列表（App 头像选择器的「预置头像」tab）
 *   GET /{code}/image  图片本体，从 classpath:avatar-preset/{code}.png 读取
 *
 * 公开原因：读者作品详情会直接使用预置头像 URL，游客必须能读到图片。
 * 安全：code 只允许小写字母/数字/下划线；未命中时返回 404。
 *
 * @author smartscript
 */
@RestController
@RequestMapping("/api/v1/content")
public class AppAvatarPresetController
{
    private static final String IMAGE_DIR = "avatar-preset/";

    private static final Duration CACHE_TTL = Duration.ofDays(7);

    private final IAppWorkCharacterService characterService;

    public AppAvatarPresetController(IAppWorkCharacterService characterService)
    {
        this.characterService = characterService;
    }

    @GetMapping("/avatar-presets")
    public AppApiResponse<List<SysAvatarPreset>> list()
    {
        return AppApiResponse.ok(characterService.listPresets());
    }

    @GetMapping("/avatar-presets/{code}/image")
    public ResponseEntity<byte[]> image(@PathVariable String code)
    {
        if (code == null || !code.matches("[a-z0-9_]{1,40}"))
        {
            return ResponseEntity.notFound().build();
        }
        ClassPathResource resource = new ClassPathResource(IMAGE_DIR + code + ".png");
        if (!resource.exists())
        {
            return ResponseEntity.notFound().build();
        }
        try (InputStream input = resource.getInputStream())
        {
            byte[] bytes = input.readAllBytes();
            return ResponseEntity.ok()
                    .contentType(MediaType.IMAGE_PNG)
                    .cacheControl(CacheControl.maxAge(CACHE_TTL).cachePublic())
                    .body(bytes);
        }
        catch (IOException e)
        {
            return ResponseEntity.internalServerError().build();
        }
    }
}
