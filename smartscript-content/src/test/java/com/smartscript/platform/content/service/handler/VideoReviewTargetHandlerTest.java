package com.smartscript.platform.content.service.handler;

import com.smartscript.platform.content.domain.SysWorkVideo;
import com.smartscript.platform.content.mapper.SysWorkVideoMapper;
import com.smartscript.platform.review.domain.ReviewRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 视频审核回写处理器测试：审核状态流转后把结果写回 sys_work_video。
 */
@ExtendWith(MockitoExtension.class)
class VideoReviewTargetHandlerTest {

    @Mock
    private SysWorkVideoMapper videoMapper;

    @InjectMocks
    private VideoReviewTargetHandler handler;

    private ReviewRecord record(Long targetId) {
        ReviewRecord r = new ReviewRecord();
        r.setTargetType("video");
        r.setTargetId(targetId);
        r.setStatus("pending");
        return r;
    }

    private SysWorkVideo video(Long videoId) {
        SysWorkVideo v = new SysWorkVideo();
        v.setVideoId(videoId);
        v.setStatus("reviewing");
        v.setIsDeleted(0);
        return v;
    }

    private SysWorkVideo capturedPatch(String to) {
        handler.onReviewStatusChanged(record(9L), "pending", to, 31L);
        ArgumentCaptor<SysWorkVideo> captor = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper).updateVideo(captor.capture());
        return captor.getValue();
    }

    @Test
    void approved_置为approved() {
        when(videoMapper.selectVideoById(9L)).thenReturn(video(9L));

        SysWorkVideo patch = capturedPatch("approved");

        assertEquals(9L, patch.getVideoId());
        assertEquals("approved", patch.getStatus());
    }

    @Test
    void revision_置为revision() {
        when(videoMapper.selectVideoById(9L)).thenReturn(video(9L));

        assertEquals("revision", capturedPatch("revision").getStatus());
    }

    @Test
    void rejected_置为rejected() {
        when(videoMapper.selectVideoById(9L)).thenReturn(video(9L));

        assertEquals("rejected", capturedPatch("rejected").getStatus());
    }

    @Test
    void pending或其他状态不改动() {
        handler.onReviewStatusChanged(record(9L), "pending", "pending", 31L);

        verify(videoMapper, never()).updateVideo(any());
    }

    @Test
    void targetId为空不改动() {
        handler.onReviewStatusChanged(record(null), "pending", "approved", 31L);

        verify(videoMapper, never()).updateVideo(any());
    }

    @Test
    void 视频不存在时静默跳过() {
        when(videoMapper.selectVideoById(9L)).thenReturn(null);

        assertDoesNotThrow(() -> handler.onReviewStatusChanged(record(9L), "pending", "approved", 31L));
        verify(videoMapper, never()).updateVideo(any());
    }
}
