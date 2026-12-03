package com.smartscript.platform.content.controller.app;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.smartscript.platform.api.AppApiResponse;
import com.smartscript.platform.content.exception.AppUserWorkUnauthorizedException;
import com.smartscript.platform.content.service.IAppWorkVideoService;
import com.smartscript.platform.identity.IdentityProvider;

class AppVideoCollectionControllerTest
{
    private static final Long OWNER = 7L;
    private static final Long WORK_ID = 3L;

    private IAppWorkVideoService service;
    private IdentityProvider identityProvider;
    private AppVideoCollectionController controller;

    @BeforeEach
    void setUp()
    {
        service = mock(IAppWorkVideoService.class);
        identityProvider = mock(IdentityProvider.class);
        controller = new AppVideoCollectionController(service, identityProvider);
        when(identityProvider.currentUserId()).thenReturn(OWNER);
    }

    @Test
    void list_未登录返回401()
    {
        when(identityProvider.currentUserId()).thenReturn(null);

        assertThrows(AppUserWorkUnauthorizedException.class, () -> controller.list(null, null));
        verify(service, never()).listCollections(anyLong(), any(), any());
    }

    @Test
    void list_返回service结果()
    {
        List<Map<String, Object>> rows = List.of(Map.of("workId", WORK_ID));
        when(service.listCollections(OWNER, "长夜", "producing")).thenReturn(rows);

        AppApiResponse<?> response = controller.list("长夜", "producing");

        assertEquals(200, response.getCode());
        assertSame(rows, response.getData());
        verify(service).listCollections(OWNER, "长夜", "producing");
    }

    @Test
    void detail_返回service结果()
    {
        Map<String, Object> data = Map.of("work", Map.of("workId", WORK_ID));
        when(service.getCollectionDetail(OWNER, WORK_ID)).thenReturn(data);

        AppApiResponse<?> response = controller.detail(WORK_ID);

        assertEquals(200, response.getCode());
        assertSame(data, response.getData());
    }

    @Test
    void detail_越权异常映射为404()
    {
        when(service.getCollectionDetail(OWNER, WORK_ID))
                .thenThrow(new SecurityException("无权访问该作品"));

        assertEquals(404, controller.detail(WORK_ID).getCode());
    }

    @Test
    void detail_作品不存在映射为400()
    {
        when(service.getCollectionDetail(OWNER, WORK_ID))
                .thenThrow(new IllegalArgumentException("作品不存在"));

        assertEquals(400, controller.detail(WORK_ID).getCode());
    }
}
