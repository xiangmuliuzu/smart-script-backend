package com.smartscript.platform.content.controller.app;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.smartscript.platform.api.AppApiResponse;
import com.smartscript.platform.content.exception.AppUserWorkUnauthorizedException;
import com.smartscript.platform.content.service.IAppWorkVideoService;
import com.smartscript.platform.identity.IdentityProvider;

/**
 * 创作者视频合集接口。
 *
 * 合集是同一作品下全部视频的分组视图，不单独建表，也不承载审核状态；
 * 每条视频仍独立提交审核与发布。
 *
 * 路由前缀：/api/v1/content/video-collections。
 * 鉴权：需登录；用户 ID 只取自 {@link IdentityProvider}，归属校验在服务层完成。
 */
@RestController
@PreAuthorize("@contentAuthorAccess.allowed()")
@RequestMapping("/api/v1/content/video-collections")
public class AppVideoCollectionController
{
    private static final int CODE_BAD_REQUEST = 400;

    private static final int CODE_NOT_FOUND = 404;

    private final IAppWorkVideoService videoService;
    private final IdentityProvider identityProvider;

    public AppVideoCollectionController(IAppWorkVideoService videoService, IdentityProvider identityProvider)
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
            return AppApiResponse.ok(videoService.listCollections(userId, keyword, status));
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

    @GetMapping("/{workId}")
    public AppApiResponse<?> detail(@PathVariable Long workId)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(videoService.getCollectionDetail(userId, workId));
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
