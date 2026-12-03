package com.smartscript.platform.review.service;

import com.smartscript.platform.review.domain.ReviewRecord;
import com.smartscript.platform.review.domain.vo.WorkChapterVO;
import com.smartscript.platform.review.domain.vo.WorkContentVO;
import com.smartscript.platform.review.mapper.ReviewRecordMapper;
import com.smartscript.platform.review.mapper.ReviewWorkContentMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 审核内容查询的视频分支测试：视频审核返回视频信息与唯一来源分镜。
 */
@ExtendWith(MockitoExtension.class)
class ReviewServiceVideoContentTest {

    @Mock
    private ReviewRecordMapper reviewRecordMapper;

    @Mock
    private ReviewWorkContentMapper reviewWorkContentMapper;

    @InjectMocks
    private ReviewService reviewService;

    private ReviewRecord record(String targetType, Long targetId) {
        ReviewRecord r = new ReviewRecord();
        r.setReviewId(7L);
        r.setTargetType(targetType);
        r.setTargetId(targetId);
        r.setStatus("pending");
        return r;
    }

    private Map<String, Object> videoRow() {
        Map<String, Object> video = new LinkedHashMap<>();
        video.put("videoId", 501L);
        video.put("videoNo", "VD202612020001");
        video.put("title", "长夜");
        video.put("workId", 84L);
        video.put("workTitle", "长夜剧本");
        return video;
    }

    @Test
    void selectReviewContent_video返回视频与唯一来源分镜() {
        when(reviewRecordMapper.selectReviewRecordById(7L)).thenReturn(record("video", 501L));
        Map<String, Object> video = videoRow();
        when(reviewWorkContentMapper.selectVideoContent(501L)).thenReturn(video);
        Map<String, Object> storyboard = new LinkedHashMap<>();
        storyboard.put("storyboardId", 9001L);
        storyboard.put("chapterNo", 1);
        storyboard.put("chapterTitle", "第一章");
        storyboard.put("content", "<div data-script-document=\"1\"><p>分镜内容</p></div>");
        when(reviewWorkContentMapper.selectVideoStoryboard(501L)).thenReturn(storyboard);

        Map<String, Object> data = reviewService.selectReviewContent(7L);

        assertNotNull(data);
        assertEquals(7L, data.get("reviewId"));
        assertEquals("video", data.get("targetType"));
        assertSame(video, data.get("video"));
        assertFalse(data.containsKey("episodes"));
        assertFalse(data.containsKey("storyboards"));
        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) data.get("storyboard");
        assertEquals(9001L, out.get("storyboardId"));
        assertEquals("分镜内容", out.get("content"));
    }

    @Test
    void selectReviewContent_video无来源分镜时storyboard为null() {
        when(reviewRecordMapper.selectReviewRecordById(7L)).thenReturn(record("video", 501L));
        when(reviewWorkContentMapper.selectVideoContent(501L)).thenReturn(videoRow());
        when(reviewWorkContentMapper.selectVideoStoryboard(501L)).thenReturn(null);

        Map<String, Object> data = reviewService.selectReviewContent(7L);

        assertNull(data.get("storyboard"));
    }

    @Test
    void selectReviewContent_work仍走原分支() {
        when(reviewRecordMapper.selectReviewRecordById(7L)).thenReturn(record("work", 84L));
        WorkContentVO work = new WorkContentVO();
        work.setWorkId(84L);
        work.setTitle("测试剧本");
        when(reviewWorkContentMapper.selectWorkContent(84L)).thenReturn(work);
        WorkChapterVO chapter = new WorkChapterVO();
        chapter.setChapterId(1L);
        chapter.setChapterNo(1);
        chapter.setChapterTitle("第一章");
        chapter.setContent("<p>正文A</p>");
        when(reviewWorkContentMapper.selectWorkChapters(84L)).thenReturn(List.of(chapter));

        Map<String, Object> data = reviewService.selectReviewContent(7L);

        assertNotNull(data);
        assertEquals(84L, data.get("workId"));
        assertSame(work, data.get("work"));
        assertNull(data.get("targetType"));
        verify(reviewWorkContentMapper, never()).selectVideoContent(any());
    }
}
