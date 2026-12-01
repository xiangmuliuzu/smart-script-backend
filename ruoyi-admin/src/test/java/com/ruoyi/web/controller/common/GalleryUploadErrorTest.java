package com.ruoyi.web.controller.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.web.controller.content.GalleryAdminController;
import com.smartscript.platform.user.exception.AppAuthException;
import com.smartscript.platform.user.service.AppFileUploadService;

class GalleryUploadErrorTest
{
    @Test
    void mapsAppUploadErrorsToAdminResponses()
    {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AppFileUploadService service = mock(AppFileUploadService.class);
        GalleryAdminController controller = new GalleryAdminController(jdbc, service);
        MockMultipartFile file = new MockMultipartFile("file", "test.png", "image/png", new byte[]{1});
        when(service.uploadImage(any())).thenThrow(new AppAuthException(40000, 400, "图片格式或大小不符合要求"))
                .thenThrow(new AppAuthException(41300, 413, "too large"))
                .thenThrow(new AppAuthException(50000, 500, "internal details"));
        AjaxResult invalid = controller.upload(file, "素材", "other", null);
        AjaxResult large = controller.upload(file, "素材", "other", null);
        AjaxResult failure = controller.upload(file, "素材", "other", null);
        assertEquals  (400, invalid.get("code"));
        assertEquals("图片格式或大小不符合要求", invalid.get("msg"));
        assertEquals(413, large.get("code"));
        assertEquals("图片不能超过5MB", large.get("msg"));
        assertEquals(500, failure.get("code"));
        assertEquals("上传失败，请稍后重试", failure.get("msg"));
        verifyNoInteractions(jdbc);
    }

    @Test
    void batchEditPreservesUnspecifiedTypeOrStyle()
    {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        GalleryAdminController controller = spy(new GalleryAdminController(jdbc, mock(AppFileUploadService.class)));
        doReturn("admin").when(controller).getUsername();
        String sql = "UPDATE sys_gallery_image SET type=COALESCE(?,type),style=COALESCE(?,style),update_by=?,update_time=NOW() WHERE id IN (?,?)";
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(2);

        GalleryAdminController.BatchEditRequest request = new GalleryAdminController.BatchEditRequest();
        request.setIds(Arrays.asList(1L, 2L));
        request.setType("character");
        assertEquals(200, controller.batchEdit(request).get("code"));
        verify(jdbc).update(sql, new Object[]{"character", null, "admin", 1L, 2L});

        request.setType(null);
        request.setStyle("2d");
        assertEquals(200, controller.batchEdit(request).get("code"));
        verify(jdbc).update(sql, new Object[]{null, "2d", "admin", 1L, 2L});
    }

    @Test
    void batchEditRejectsWhenBothFieldsAreNull()
    {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        GalleryAdminController controller = new GalleryAdminController(jdbc, mock(AppFileUploadService.class));
        GalleryAdminController.BatchEditRequest request = new GalleryAdminController.BatchEditRequest();
        request.setIds(Arrays.asList(1L, 2L));
        assertEquals(500, controller.batchEdit(request).get("code"));
        verifyNoInteractions(jdbc);
    }
}
