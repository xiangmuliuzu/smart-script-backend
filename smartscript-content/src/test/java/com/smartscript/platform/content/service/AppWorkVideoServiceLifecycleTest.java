package com.smartscript.platform.content.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.domain.SysWorkStoryboard;
import com.smartscript.platform.content.domain.SysWorkVideo;
import com.smartscript.platform.content.domain.SysWorkVideoVersion;
import com.smartscript.platform.content.dto.AppWorkVideoUpdateDto;
import com.smartscript.platform.content.exception.AiServiceUnavailableException;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.content.mapper.SysWorkChapterMapper;
import com.smartscript.platform.content.mapper.SysWorkReviewRecordMapper;
import com.smartscript.platform.content.mapper.SysWorkStoryboardMapper;
import com.smartscript.platform.content.mapper.SysWorkVideoMapper;
import com.smartscript.platform.content.mapper.SysWorkVideoVersionMapper;
import com.smartscript.platform.content.service.impl.AppWorkVideoServiceImpl;

@ExtendWith(MockitoExtension.class)
class AppWorkVideoServiceLifecycleTest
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
    private IVisualModelService visualModelService;
    @Mock
    private VideoAssetStorage videoAssetStorage;

    @InjectMocks
    private AppWorkVideoServiceImpl service;

    private static SysWorkVideo video(String status)
    {
        return video(status, null);
    }

    private static SysWorkVideo video(String status, String generationStatus)
    {
        SysWorkVideo v = new SysWorkVideo();
        v.setVideoId(100L);
        v.setOwnerId(7L);
        v.setWorkId(3L);
        v.setSourceStoryboardId(9001L);
        v.setStatus(status);
        v.setGenerationStatus(generationStatus);
        v.setIsDeleted(0);
        return v;
    }

    private static SysWorkVideo readyVideo(String status)
    {
        SysWorkVideo v = video(status, "succeeded");
        v.setVideoUrl("https://cdn.example.com/video.mp4");
        return v;
    }

    private static SysWorkStoryboard storyboard(String content)
    {
        SysWorkStoryboard s = new SysWorkStoryboard();
        s.setStoryboardId(9001L);
        s.setWorkId(3L);
        s.setChapterId(11L);
        s.setChapterTitle("第一章");
        s.setContent(content);
        s.setWordCount(content.length());
        return s;
    }

    private void stubDetailReads()
    {
        when(videoMapper.selectVideoRowById(100L)).thenReturn(Map.of("videoId", 100L));
        when(versionMapper.selectVersionRowsByVideoId(100L)).thenReturn(List.of());
        when(reviewRecordMapper.selectByTarget("video", 100L)).thenReturn(List.of());
        SysWork work = new SysWork();
        work.setWorkId(3L);
        work.setTitle("剧本");
        when(workMapper.selectWorkById(3L)).thenReturn(work);
    }

    private void stubStoryboard(String content)
    {
        when(storyboardMapper.selectById(9001L)).thenReturn(storyboard(content));
    }

    private void stubVersionInsert(int maxNo)
    {
        when(versionMapper.selectMaxVersionNo(100L)).thenReturn(maxNo);
        when(versionMapper.insertVersion(any())).thenAnswer(inv -> {
            ((SysWorkVideoVersion) inv.getArgument(0)).setVersionId(555L);
            return 1;
        });
    }

    @Test
    void sync_审核中禁止()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("reviewing"));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.syncVideo(7L, 100L));
        assertEquals("审核中，不能同步分镜", ex.getMessage());
    }

    @Test
    void sync_无来源分镜禁止()
    {
        SysWorkVideo v = video("draft");
        v.setSourceStoryboardId(null);
        when(videoMapper.selectVideoById(100L)).thenReturn(v);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.syncVideo(7L, 100L));
        assertEquals("该视频没有来源分镜，无法同步", ex.getMessage());
    }

    @Test
    void sync_来源分镜已删除禁止()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("draft"));
        when(storyboardMapper.selectById(9001L)).thenReturn(null);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.syncVideo(7L, 100L));
        assertEquals("来源分镜已删除，无法同步", ex.getMessage());
    }

    @Test
    void sync_写入新版本并重新提交生成()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("draft"));
        stubStoryboard("一二三四五");
        stubVersionInsert(2);
        when(generationClient.submit(anyString())).thenReturn("task-9");
        stubDetailReads();

        service.syncVideo(7L, 100L);

        ArgumentCaptor<SysWorkVideoVersion> version = ArgumentCaptor.forClass(SysWorkVideoVersion.class);
        verify(versionMapper).insertVersion(version.capture());
        assertEquals(3, version.getValue().getVersionNo());
        assertEquals("分镜同步", version.getValue().getNote());
        assertTrue(version.getValue().getManifestJson().contains("9001"));

        ArgumentCaptor<SysWorkVideo> patches = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper, times(2)).updateVideo(patches.capture());
        SysWorkVideo reset = patches.getAllValues().get(0);
        assertEquals(555L, reset.getCurrentVersionId());
        assertEquals(5, reset.getDurationSeconds());
        assertEquals("submitting", reset.getGenerationStatus());
        assertEquals("", reset.getVideoUrl());
        SysWorkVideo submitted = patches.getAllValues().get(1);
        assertEquals("queued", submitted.getGenerationStatus());
        assertEquals("task-9", submitted.getGenerationTaskId());
    }

    @Test
    void sync_生成提交失败标记failed()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("draft"));
        stubStoryboard("分镜内容");
        stubVersionInsert(0);
        when(generationClient.submit(anyString()))
                .thenThrow(new AiServiceUnavailableException("视频生成服务未连接"));
        stubDetailReads();

        service.syncVideo(7L, 100L);

        ArgumentCaptor<SysWorkVideo> patches = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper, times(2)).updateVideo(patches.capture());
        SysWorkVideo failed = patches.getAllValues().get(1);
        assertEquals("failed", failed.getGenerationStatus());
        assertEquals("视频生成服务未连接", failed.getGenerationError());
    }

    @Test
    void update_审核中禁止()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("reviewing"));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.updateVideo(7L, 100L, new AppWorkVideoUpdateDto()));
        assertEquals("审核中，不能修改视频", ex.getMessage());
    }

    @Test
    void update_只改标题简介封面()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("draft"));
        stubDetailReads();

        AppWorkVideoUpdateDto form = new AppWorkVideoUpdateDto();
        form.setTitle("  新标题  ");
        form.setSummary("新简介");
        form.setCoverUrl("https://cdn/cover.jpg");

        service.updateVideo(7L, 100L, form);

        ArgumentCaptor<SysWorkVideo> patch = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper).updateVideo(patch.capture());
        assertEquals(100L, patch.getValue().getVideoId());
        assertEquals("新标题", patch.getValue().getTitle());
        assertEquals("新简介", patch.getValue().getSummary());
        assertEquals("https://cdn/cover.jpg", patch.getValue().getCoverUrl());
        assertNull(patch.getValue().getStatus());
        assertNull(patch.getValue().getPublishedAt());
    }

    @Test
    void delete_审核中或已发布禁止()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("reviewing"));
        IllegalStateException reviewing = assertThrows(IllegalStateException.class,
                () -> service.deleteVideo(7L, 100L));
        assertEquals("审核中或已发布的视频不能删除", reviewing.getMessage());

        when(videoMapper.selectVideoById(100L)).thenReturn(video("published"));
        IllegalStateException published = assertThrows(IllegalStateException.class,
                () -> service.deleteVideo(7L, 100L));
        assertEquals("审核中或已发布的视频不能删除", published.getMessage());

        verify(videoMapper, never()).softDeleteVideo(anyLong());
    }

    @Test
    void delete_草稿可删()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("draft"));

        service.deleteVideo(7L, 100L);

        verify(videoMapper).softDeleteVideo(100L);
    }

    @Test
    void publish_非审核通过禁止()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("draft"));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.publishVideo(7L, 100L));
        assertEquals("只有审核通过的视频可以发布", ex.getMessage());
    }

    @Test
    void publish_生成未完成禁止()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("approved", "queued"));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.publishVideo(7L, 100L));
        assertEquals("视频尚未生成完成，不能发布", ex.getMessage());
    }

    @Test
    void publish_通过后置发布状态与时间()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(readyVideo("approved"));
        stubDetailReads();

        service.publishVideo(7L, 100L);

        ArgumentCaptor<SysWorkVideo> patch = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper).updateVideo(patch.capture());
        assertEquals("published", patch.getValue().getStatus());
        assertNotNull(patch.getValue().getPublishedAt());
    }

    @Test
    void offline_仅已发布可下架()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(video("draft"));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.offlineVideo(7L, 100L));
        assertEquals("只有已发布的视频可以下架", ex.getMessage());
    }

    @Test
    void offline_下架后可再次发布()
    {
        when(videoMapper.selectVideoById(100L)).thenReturn(readyVideo("offline"));
        stubDetailReads();

        service.publishVideo(7L, 100L);

        ArgumentCaptor<SysWorkVideo> patch = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper).updateVideo(patch.capture());
        assertEquals("published", patch.getValue().getStatus());
    }
}
