package com.smartscript.platform.content.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.smartscript.platform.content.domain.SysWorkReviewRecord;
import com.smartscript.platform.content.domain.SysWorkVideo;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.content.mapper.SysWorkChapterMapper;
import com.smartscript.platform.content.mapper.SysWorkReviewRecordMapper;
import com.smartscript.platform.content.mapper.SysWorkStoryboardMapper;
import com.smartscript.platform.content.mapper.SysWorkVideoMapper;
import com.smartscript.platform.content.mapper.SysWorkVideoVersionMapper;
import com.smartscript.platform.content.service.impl.AppWorkVideoServiceImpl;

@ExtendWith(MockitoExtension.class)
class AppWorkVideoServiceReviewTest
{
    @Mock
    private SysWorkVideoMapper videoMapper;
    @Mock
    private SysWorkVideoVersionMapper versionMapper;
    @Mock
    private SysContentWorkMapper workMapper;
    @Mock
    private SysWorkStoryboardMapper storyboardMapper;
    @Mock
    private SysWorkChapterMapper chapterMapper;
    @Mock
    private SysWorkReviewRecordMapper reviewRecordMapper;
    @Mock
    private VideoGenerationClient generationClient;
    @Mock
    private VideoAssetStorage videoAssetStorage;

    @InjectMocks
    private AppWorkVideoServiceImpl service;

    private static SysWorkVideo video(String status)
    {
        SysWorkVideo v = new SysWorkVideo();
        v.setVideoId(100L);
        v.setOwnerId(7L);
        v.setWorkId(3L);
        v.setStatus(status);
        v.setIsDeleted(0);
        return v;
    }

    private static SysWorkVideo readyVideo(String status)
    {
        SysWorkVideo v = video(status);
        v.setGenerationStatus("succeeded");
        v.setVideoUrl("https://cdn.example.com/video.mp4");
        return v;
    }

    @Test
    void submitReview_生成未完成报错()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("draft"));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.submitReview(7L, 100L));
        assertEquals("视频还未生成完成，生成成功后才能提交审核", ex.getMessage());
        verify(reviewRecordMapper, never()).insertRecord(any());
    }

    @Test
    void submitReview_生成失败报错()
    {
        SysWorkVideo v = video("draft");
        v.setGenerationStatus("failed");
        v.setGenerationError("模型未开通");
        when(videoMapper.selectVideoById(100L)).thenReturn(v);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.submitReview(7L, 100L));
        assertEquals("视频还未生成完成，生成成功后才能提交审核", ex.getMessage());
    }

    @Test
    void submitReview_已有进行中审核时报错()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(readyVideo("draft"));
        when(reviewRecordMapper.countPendingByTarget("video", 100L)).thenReturn(1);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.submitReview(7L, 100L));
        assertEquals("视频正在审核中，请勿重复提交", ex.getMessage());
    }

    @Test
    void submitReview_并发抢先置为审核中时不再插入记录()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(readyVideo("draft"));
        when(reviewRecordMapper.countPendingByTarget("video", 100L)).thenReturn(0);
        when(videoMapper.updateStatusIfSubmittable(100L)).thenReturn(0);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.submitReview(7L, 100L));
        assertEquals("视频正在审核中，请勿重复提交", ex.getMessage());
        verify(reviewRecordMapper, never()).insertRecord(any());
    }

    @Test
    void submitReview_写审核记录并置审核中()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(readyVideo("draft"));
        when(reviewRecordMapper.countPendingByTarget("video", 100L)).thenReturn(0);
        when(videoMapper.updateStatusIfSubmittable(100L)).thenReturn(1);
        when(reviewRecordMapper.countTodayByPrefix(anyString())).thenReturn(4);
        when(reviewRecordMapper.insertRecord(any())).thenAnswer(inv -> {
            ((SysWorkReviewRecord) inv.getArgument(0)).setReviewId(900L);
            return 1;
        });

        Map<String, Object> result = service.submitReview(7L, 100L);

        ArgumentCaptor<SysWorkReviewRecord> record = ArgumentCaptor.forClass(SysWorkReviewRecord.class);
        verify(reviewRecordMapper).insertRecord(record.capture());
        assertEquals("video", record.getValue().getTargetType());
        assertEquals(100L, record.getValue().getTargetId());
        assertEquals(7L, record.getValue().getSubmitterId());
        assertEquals("pending", record.getValue().getStatus());
        assertEquals("pending", record.getValue().getReviewResult());
        String prefix = "RV" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        assertEquals(prefix + "005", record.getValue().getReviewNo());

        ArgumentCaptor<SysWorkVideo> patch = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper).updateVideo(patch.capture());
        assertEquals("reviewing", patch.getValue().getStatus());
        assertEquals(900L, patch.getValue().getLatestReviewId());
        assertEquals(900L, result.get("reviewId"));
    }

    @Test
    void submitReview_非本人抛SecurityException()
    {
        SysWorkVideo other = readyVideo("draft");
        other.setOwnerId(99L);
        when(videoMapper.selectVideoById(100L)).thenReturn(other);

        assertThrows(SecurityException.class, () -> service.submitReview(7L, 100L));
        verify(videoMapper, never()).updateStatusIfSubmittable(anyLong());
    }

    @Test
    void submitReview_草稿以外可提交()
    {
        when(reviewRecordMapper.countPendingByTarget("video", 100L)).thenReturn(0);
        when(videoMapper.updateStatusIfSubmittable(100L)).thenReturn(1);
        when(reviewRecordMapper.countTodayByPrefix(anyString())).thenReturn(0);
        when(reviewRecordMapper.insertRecord(any())).thenAnswer(inv -> {
            ((SysWorkReviewRecord) inv.getArgument(0)).setReviewId(901L);
            return 1;
        });

        when(videoMapper.selectVideoById(100L)).thenReturn(readyVideo("revision"));
        service.submitReview(7L, 100L);

        when(videoMapper.selectVideoById(100L)).thenReturn(readyVideo("rejected"));
        service.submitReview(7L, 100L);

        verify(reviewRecordMapper, times(2)).insertRecord(any());
        verify(videoMapper, times(2)).updateVideo(any());
    }

    @Test
    void reviewRecords_非本人抛SecurityException()
    {
        SysWorkVideo other = video("draft");
        other.setOwnerId(99L);
        when(videoMapper.selectVideoById(100L)).thenReturn(other);

        assertThrows(SecurityException.class, () -> service.listReviewRecords(7L, 100L));
    }

    @Test
    void reviewRecords_返回本视频记录() throws Exception
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("reviewing"));
        Date createdAt = new SimpleDateFormat("yyyy-MM-dd HH:mm").parse("2026-12-02 10:30");
        SysWorkReviewRecord record = new SysWorkReviewRecord();
        record.setReviewId(900L);
        record.setReviewNo("RV20261202001");
        record.setStatus("pending");
        record.setReviewResult("pending");
        record.setReviewOpinion("请补充字幕");
        record.setCreatedAt(createdAt);
        when(reviewRecordMapper.selectByTarget("video", 100L)).thenReturn(List.of(record));

        List<Map<String, Object>> rows = service.listReviewRecords(7L, 100L);

        assertEquals(1, rows.size());
        Map<String, Object> row = rows.get(0);
        assertEquals(900L, row.get("reviewId"));
        assertEquals("RV20261202001", row.get("reviewNo"));
        assertEquals("pending", row.get("status"));
        assertEquals("pending", row.get("reviewResult"));
        assertEquals("请补充字幕", row.get("reviewOpinion"));
        assertEquals("2026-12-02 10:30", row.get("createdAt"));
    }
}
