package com.smartscript.platform.content.controller.app;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.smartscript.platform.api.AppApiResponse;
import com.smartscript.platform.content.dto.AppWorkVideoCreateDto;
import com.smartscript.platform.content.dto.AppWorkVideoUpdateDto;
import com.smartscript.platform.content.exception.AppUserWorkUnauthorizedException;
import com.smartscript.platform.content.service.IAppWorkVideoService;
import com.smartscript.platform.identity.IdentityProvider;

class AppWorkVideoControllerTest
{
    private static final Long OWNER = 7L;
    private static final Long VIDEO_ID = 100L;

    private IAppWorkVideoService service;
    private IdentityProvider identityProvider;
    private AppWorkVideoController controller;

    @BeforeEach
    void setUp()
    {
        service = mock(IAppWorkVideoService.class);
        identityProvider = mock(IdentityProvider.class);
        controller = new AppWorkVideoController(service, identityProvider);
        when(identityProvider.currentUserId()).thenReturn(OWNER);
    }

    @Test
    void list_未登录返回401()
    {
        when(identityProvider.currentUserId()).thenReturn(null);

        assertThrows(AppUserWorkUnauthorizedException.class, () -> controller.list(null, null));
        verify(service, never()).listVideos(anyLong(), any(), any());
    }

    @Test
    void list_返回service结果()
    {
        List<Map<String, Object>> rows = List.of(Map.of("videoId", VIDEO_ID));
        when(service.listVideos(OWNER, "长夜", "draft")).thenReturn(rows);

        AppApiResponse<?> response = controller.list("长夜", "draft");

        assertEquals(200, response.getCode());
        assertSame(rows, response.getData());
        verify(service).listVideos(OWNER, "长夜", "draft");
    }

    @Test
    void detail_越权异常映射为404()
    {
        when(service.getVideoDetail(OWNER, VIDEO_ID))
                .thenThrow(new SecurityException("无权访问该视频"));

        assertEquals(404, controller.detail(VIDEO_ID).getCode());
    }

    @Test
    void create_参数错误映射为400()
    {
        when(service.createVideo(eq(OWNER), any(AppWorkVideoCreateDto.class)))
                .thenThrow(new IllegalArgumentException("视频名称不能为空"));

        assertEquals(400, controller.create(new AppWorkVideoCreateDto()).getCode());
    }

    @Test
    void submitReview_状态错误映射为400()
    {
        when(service.submitReview(OWNER, VIDEO_ID))
                .thenThrow(new IllegalStateException("当前状态不能提交审核"));

        assertEquals(400, controller.submitReview(VIDEO_ID).getCode());
    }

    @Test
    void delete_成功返回200()
    {
        AppApiResponse<?> response = controller.delete(VIDEO_ID);

        assertEquals(200, response.getCode());
        verify(service).deleteVideo(OWNER, VIDEO_ID);
    }
}
