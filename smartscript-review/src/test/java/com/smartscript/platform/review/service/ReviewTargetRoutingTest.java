package com.smartscript.platform.review.service;

import com.smartscript.platform.review.domain.ReviewRecord;
import com.smartscript.platform.review.mapper.ReviewLogMapper;
import com.smartscript.platform.review.mapper.ReviewRecordMapper;
import com.smartscript.platform.review.mapper.ReviewWorkContentMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 审核目标处理器路由测试：非作品目标按 targetType 路由到 ReviewTargetHandler。
 */
@ExtendWith(MockitoExtension.class)
class ReviewTargetRoutingTest {

    @Mock
    private ReviewRecordMapper reviewRecordMapper;

    @Mock
    private ReviewWorkContentMapper reviewWorkContentMapper;

    @Mock
    private ReviewLogMapper reviewLogMapper;

    @Mock
    private ReviewTargetHandler handler;

    @InjectMocks
    private ReviewService reviewService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(reviewService, "targetHandlers", List.of(handler));
    }

    private ReviewRecord record(String status) {
        ReviewRecord r = new ReviewRecord();
        r.setReviewId(1L);
        r.setStatus(status);
        return r;
    }

    @Test
    void video目标调用处理器() {
        ReviewRecord pending = record("pending");
        pending.setTargetType("video");
        pending.setTargetId(501L);
        when(reviewRecordMapper.selectReviewRecordById(1L)).thenReturn(pending);
        when(reviewRecordMapper.updateReviewRecord(any())).thenReturn(1);
        when(handler.targetType()).thenReturn("video");

        Map<String, Object> r = reviewService.operateReview(1L, "approved", "内容合格", 1L, "管理员");

        assertEquals(200, r.get("code"));
        verify(handler).onReviewStatusChanged(pending, "pending", "approved", 1L);
    }

    @Test
    void work目标不调用处理器() {
        ReviewRecord pending = record("pending");
        pending.setTargetType("work");
        pending.setTargetId(301L);
        when(reviewRecordMapper.selectReviewRecordById(1L)).thenReturn(pending);
        when(reviewRecordMapper.updateReviewRecord(any())).thenReturn(1);

        assertEquals(200, reviewService.operateReview(1L, "approved", "内容合格", 1L, "管理员").get("code"));

        verify(handler, never()).onReviewStatusChanged(any(), any(), any(), any());
    }

    @Test
    void 没有处理器时不影响返回() {
        ReflectionTestUtils.setField(reviewService, "targetHandlers", List.of());
        ReviewRecord pending = record("pending");
        pending.setTargetType("video");
        pending.setTargetId(501L);
        when(reviewRecordMapper.selectReviewRecordById(1L)).thenReturn(pending);
        when(reviewRecordMapper.updateReviewRecord(any())).thenReturn(1);

        assertEquals(200, reviewService.operateReview(1L, "approved", "内容合格", 1L, "管理员").get("code"));
    }

    @Test
    void 处理器抛异常时不被吞掉() {
        ReviewRecord pending = record("pending");
        pending.setTargetType("video");
        pending.setTargetId(501L);
        when(reviewRecordMapper.selectReviewRecordById(1L)).thenReturn(pending);
        when(reviewRecordMapper.updateReviewRecord(any())).thenReturn(1);
        when(handler.targetType()).thenReturn("video");
        RuntimeException boom = new RuntimeException("回写视频状态失败");
        doThrow(boom).when(handler).onReviewStatusChanged(any(), any(), any(), any());

        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> reviewService.operateReview(1L, "approved", "内容合格", 1L, "管理员"));
        assertSame(boom, thrown);
    }
}
