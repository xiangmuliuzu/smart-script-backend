package com.smartscript.platform.content.controller.app;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import com.smartscript.platform.api.AppApiResponse;
import com.smartscript.platform.content.dto.AppWorkVideoCreateDto;
import com.smartscript.platform.content.dto.AppWorkVideoPromptDto;
import com.smartscript.platform.content.dto.AppWorkVideoUpdateDto;
import com.smartscript.platform.content.dto.AppWorkVideoUploadDto;
import com.smartscript.platform.content.exception.AppUserWorkUnauthorizedException;
import com.smartscript.platform.content.service.IAppWorkVideoService;
import com.smartscript.platform.identity.IdentityProvider;

/**
 * 创作者视频目录接口。
 *
 * 路由前缀：/api/v1/content/videos。
 * 鉴权：需登录；用户 ID 只取自 {@link IdentityProvider}，归属校验在服务层完成。
 * 返回：App 信封 {@link AppApiResponse}（{code, message, data}）。
 *
 * @author smartscript
 */
@RestController
@PreAuthorize("@contentAuthorAccess.allowed()")
@RequestMapping("/api/v1/content/videos")
public class AppWorkVideoController
{
    /** 未登录 */
    private static final int CODE_UNAUTHORIZED = 401;

    /** 参数/状态非法 */
    private static final int CODE_BAD_REQUEST = 400;

    /** 无权限/视频不存在（统一 404，避免探测） */
    private static final int CODE_NOT_FOUND = 404;

    private final IAppWorkVideoService videoService;
    private final IdentityProvider identityProvider;

    public AppWorkVideoController(IAppWorkVideoService videoService, IdentityProvider identityProvider)
    {
        this.videoService = videoService;
        this.identityProvider = identityProvider;
    }

    @GetMapping
    public AppApiResponse<?> list(@RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.listVideos(userId, keyword, status));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    @GetMapping("/stats")
    public AppApiResponse<?> stats()
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.videoStatistics(userId));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    /** 生成视频可选的模型列表 */
    @GetMapping("/models")
    public AppApiResponse<?> models()
    {
        requireLogin();
        return AppApiResponse.ok(videoService.listVideoModels());
    }

    /** AI 生成视频记录：按剧本查看每次生成的模型、时长与结果 */
    @GetMapping("/records")
    public AppApiResponse<?> records(@RequestParam Long workId)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.listGenerationRecords(userId, workId));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    @PostMapping
    public AppApiResponse<?> create(@RequestBody AppWorkVideoCreateDto form)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.createVideo(userId, form));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    /** 自由创作视频：不关联剧本、分镜与人物资产，只按提示词生成。 */
    @PostMapping("/prompt")
    public AppApiResponse<?> createFromPrompt(@RequestBody AppWorkVideoPromptDto form)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.createPromptVideo(userId, form));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    /** 创作者上传自有成片（multipart，字段 file）。 */
    @PostMapping("/upload")
    public AppApiResponse<?> upload(@ModelAttribute AppWorkVideoUploadDto form,
            @RequestParam(value = "file", required = false) MultipartFile file)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.createUploadedVideo(userId, form, file));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public AppApiResponse<?> handleUploadTooLarge(MaxUploadSizeExceededException e)
    {
        return AppApiResponse.fail(CODE_BAD_REQUEST, "视频文件过大，单个文件不能超过 500MB");
    }

    @GetMapping("/{videoId}")
    public AppApiResponse<?> detail(@PathVariable Long videoId)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.getVideoDetail(userId, videoId));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    @PutMapping("/{videoId}")
    public AppApiResponse<?> update(@PathVariable Long videoId,
            @RequestBody AppWorkVideoUpdateDto form)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.updateVideo(userId, videoId, form));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    @DeleteMapping("/{videoId}")
    public AppApiResponse<?> delete(@PathVariable Long videoId)
    {
        Long userId = requireLogin();
        try
        {
            videoService.deleteVideo(userId, videoId);
            return AppApiResponse.ok();
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    @PostMapping("/{videoId}/sync")
    public AppApiResponse<?> sync(@PathVariable Long videoId)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.syncVideo(userId, videoId));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    @PostMapping("/{videoId}/submit-review")
    public AppApiResponse<?> submitReview(@PathVariable Long videoId)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.submitReview(userId, videoId));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    @PostMapping("/{videoId}/publish")
    public AppApiResponse<?> publish(@PathVariable Long videoId)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.publishVideo(userId, videoId));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    @PostMapping("/{videoId}/offline")
    public AppApiResponse<?> offline(@PathVariable Long videoId)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.offlineVideo(userId, videoId));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    @GetMapping("/{videoId}/review-records")
    public AppApiResponse<?> reviewRecords(@PathVariable Long videoId)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.listReviewRecords(userId, videoId));
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    private Long requireLogin()
    {
        Long userId = identityProvider.currentUserId();
        if (userId == null)
        {
            throw new AppUserWorkUnauthorizedException();
        }
        return userId;
    }
}
