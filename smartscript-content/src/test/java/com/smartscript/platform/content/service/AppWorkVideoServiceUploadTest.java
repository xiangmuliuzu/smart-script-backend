package com.smartscript.platform.content.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.domain.SysWorkChapter;
import com.smartscript.platform.content.domain.SysWorkStoryboard;
import com.smartscript.platform.content.domain.SysWorkVideo;
import com.smartscript.platform.content.domain.SysWorkVideoVersion;
import com.smartscript.platform.content.dto.AppWorkVideoUploadDto;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.content.mapper.SysWorkChapterMapper;
import com.smartscript.platform.content.mapper.SysWorkReviewRecordMapper;
import com.smartscript.platform.content.mapper.SysWorkStoryboardMapper;
import com.smartscript.platform.content.mapper.SysWorkVideoMapper;
import com.smartscript.platform.content.mapper.SysWorkVideoVersionMapper;
import com.smartscript.platform.content.service.impl.AppWorkVideoServiceImpl;

@ExtendWith(MockitoExtension.class)
class AppWorkVideoServiceUploadTest
{
    private static final Long OWNER = 7L;
    private static final Long WORK_ID = 3L;
    private static final Long VIDEO_ID = 100L;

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

    private void stubWork(Long authorId)
    {
        SysWork work = new SysWork();
        work.setWorkId(WORK_ID);
        work.setTitle("长夜");
        work.setAuthorId(authorId);
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(work);
    }

    private void stubInsert()
    {
        when(videoMapper.countByNoPrefix(anyString())).thenReturn(0);
        when(videoMapper.insertVideo(any())).thenAnswer(inv -> {
            ((SysWorkVideo) inv.getArgument(0)).setVideoId(VIDEO_ID);
            return 1;
        });
        when(versionMapper.selectMaxVersionNo(VIDEO_ID)).thenReturn(0);
        when(versionMapper.insertVersion(any())).thenAnswer(inv -> {
            ((SysWorkVideoVersion) inv.getArgument(0)).setVersionId(555L);
            return 1;
        });
    }

    private void stubDetailReads()
    {
        when(videoMapper.selectVideoRowById(VIDEO_ID)).thenReturn(Map.of("videoId", VIDEO_ID));
        when(versionMapper.selectVersionRowsByVideoId(VIDEO_ID)).thenReturn(List.of());
        when(reviewRecordMapper.selectByTarget("video", VIDEO_ID)).thenReturn(List.of());
    }

    private static MockMultipartFile file()
    {
        return new MockMultipartFile("file", "旅行成片.mp4", "video/mp4", new byte[] { 1, 2, 3 });
    }

    private static AppWorkVideoUploadDto form(Long workId)
    {
        AppWorkVideoUploadDto form = new AppWorkVideoUploadDto();
        form.setWorkId(workId);
        return form;
    }

    @Test
    void upload_不绑分镜也能创建并直接可提交审核() throws IOException
    {
        stubWork(OWNER);
        stubInsert();
        when(videoAssetStorage.storeUpload(eq(VIDEO_ID), any()))
                .thenReturn("/profile/video/2026-12-03/100-abc.mp4");
        stubDetailReads();

        AppWorkVideoUploadDto form = form(WORK_ID);
        form.setSummary("我的成片");
        form.setDurationSeconds(42);

        Map<String, Object> data = service.createUploadedVideo(OWNER, form, file());

        ArgumentCaptor<SysWorkVideo> inserted = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper).insertVideo(inserted.capture());
        SysWorkVideo row = inserted.getValue();
        assertEquals("draft", row.getStatus());
        assertEquals("succeeded", row.getGenerationStatus());
        assertNull(row.getSourceStoryboardId());
        assertEquals("旅行成片", row.getTitle());
        assertEquals(42, row.getDurationSeconds());
        assertEquals(3L, row.getTotalSize());
        assertEquals(OWNER, row.getOwnerId());
        assertEquals(WORK_ID, row.getWorkId());

        ArgumentCaptor<SysWorkVideo> patch = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper).updateVideo(patch.capture());
        assertEquals("/profile/video/2026-12-03/100-abc.mp4", patch.getValue().getVideoUrl());
        assertEquals(555L, patch.getValue().getCurrentVersionId());

        ArgumentCaptor<SysWorkVideoVersion> version = ArgumentCaptor.forClass(SysWorkVideoVersion.class);
        verify(versionMapper).insertVersion(version.capture());
        assertEquals("本地上传", version.getValue().getNote());
        assertEquals(1, version.getValue().getVersionNo());
        assertTrue(version.getValue().getManifestJson().contains("upload"));

        assertTrue(data.containsKey("video"));
        verify(generationClient, never()).submit(anyString());
    }

    @Test
    void upload_绑定分镜时版本清单记录分镜() throws IOException
    {
        stubWork(OWNER);
        SysWorkStoryboard storyboard = new SysWorkStoryboard();
        storyboard.setStoryboardId(9001L);
        storyboard.setWorkId(WORK_ID);
        storyboard.setChapterId(11L);
        when(storyboardMapper.selectById(9001L)).thenReturn(storyboard);
        stubInsert();
        when(videoAssetStorage.storeUpload(eq(VIDEO_ID), any()))
                .thenReturn("/profile/video/2026-12-03/100-abc.mp4");
        stubDetailReads();

        AppWorkVideoUploadDto form = form(WORK_ID);
        form.setStoryboardId(9001L);

        service.createUploadedVideo(OWNER, form, file());

        ArgumentCaptor<SysWorkVideo> inserted = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper).insertVideo(inserted.capture());
        assertEquals(9001L, inserted.getValue().getSourceStoryboardId());
        assertEquals(11L, inserted.getValue().getSourceChapterId());

        ArgumentCaptor<SysWorkVideoVersion> version = ArgumentCaptor.forClass(SysWorkVideoVersion.class);
        verify(versionMapper).insertVersion(version.capture());
        assertTrue(version.getValue().getManifestJson().contains("9001"));
    }

    @Test
    void upload_未选择文件报错()
    {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.createUploadedVideo(OWNER, form(WORK_ID), null));
        assertEquals("请选择要上传的视频文件", ex.getMessage());
        verify(videoMapper, never()).insertVideo(any());
    }

    @Test
    void upload_未选择剧本报错()
    {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.createUploadedVideo(OWNER, new AppWorkVideoUploadDto(), file()));
        assertEquals("请选择要归入的剧本", ex.getMessage());
        verify(videoMapper, never()).insertVideo(any());
    }

    @Test
    void upload_分镜不属于该剧本报错()
    {
        stubWork(OWNER);
        SysWorkStoryboard storyboard = new SysWorkStoryboard();
        storyboard.setStoryboardId(9001L);
        storyboard.setWorkId(4L);
        when(storyboardMapper.selectById(9001L)).thenReturn(storyboard);

        AppWorkVideoUploadDto form = form(WORK_ID);
        form.setStoryboardId(9001L);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.createUploadedVideo(OWNER, form, file()));
        assertEquals("分镜不属于该剧本", ex.getMessage());
        verify(videoMapper, never()).insertVideo(any());
    }

    @Test
    void upload_他人剧本无权访问()
    {
        stubWork(8L);

        SecurityException ex = assertThrows(SecurityException.class,
                () -> service.createUploadedVideo(OWNER, form(WORK_ID), file()));
        assertEquals("无权访问该作品", ex.getMessage());
        verify(videoMapper, never()).insertVideo(any());
    }

    @Test
    void upload_关联章节时记录章节归属() throws IOException
    {
        stubWork(OWNER);
        SysWorkChapter chapter = new SysWorkChapter();
        chapter.setChapterId(12L);
        chapter.setWorkId(WORK_ID);
        chapter.setChapterTitle("第一章 出发");
        when(chapterMapper.selectChapterMeta(12L)).thenReturn(chapter);
        stubInsert();
        when(videoAssetStorage.storeUpload(eq(VIDEO_ID), any()))
                .thenReturn("/profile/video/2026-12-03/100-abc.mp4");
        stubDetailReads();

        AppWorkVideoUploadDto form = form(WORK_ID);
        form.setChapterId(12L);

        service.createUploadedVideo(OWNER, form, file());

        ArgumentCaptor<SysWorkVideo> inserted = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper).insertVideo(inserted.capture());
        assertEquals(12L, inserted.getValue().getSourceChapterId());
        assertNull(inserted.getValue().getSourceStoryboardId());

        ArgumentCaptor<SysWorkVideoVersion> version = ArgumentCaptor.forClass(SysWorkVideoVersion.class);
        verify(versionMapper).insertVersion(version.capture());
        assertTrue(version.getValue().getManifestJson().contains("\"chapterId\":12"));
        assertTrue(version.getValue().getManifestJson().contains("第一章 出发"));
    }

    @Test
    void upload_章节不属于该剧本报错()
    {
        stubWork(OWNER);
        SysWorkChapter chapter = new SysWorkChapter();
        chapter.setChapterId(12L);
        chapter.setWorkId(4L);
        when(chapterMapper.selectChapterMeta(12L)).thenReturn(chapter);

        AppWorkVideoUploadDto form = form(WORK_ID);
        form.setChapterId(12L);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.createUploadedVideo(OWNER, form, file()));
        assertEquals("章节不属于该剧本", ex.getMessage());
        verify(videoMapper, never()).insertVideo(any());
    }

    @Test
    void upload_分镜不属于所选章节报错()
    {
        stubWork(OWNER);
        SysWorkStoryboard storyboard = new SysWorkStoryboard();
        storyboard.setStoryboardId(9001L);
        storyboard.setWorkId(WORK_ID);
        storyboard.setChapterId(11L);
        when(storyboardMapper.selectById(9001L)).thenReturn(storyboard);
        SysWorkChapter chapter = new SysWorkChapter();
        chapter.setChapterId(12L);
        chapter.setWorkId(WORK_ID);
        when(chapterMapper.selectChapterMeta(12L)).thenReturn(chapter);

        AppWorkVideoUploadDto form = form(WORK_ID);
        form.setStoryboardId(9001L);
        form.setChapterId(12L);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.createUploadedVideo(OWNER, form, file()));
        assertEquals("分镜不属于所选章节", ex.getMessage());
        verify(videoMapper, never()).insertVideo(any());
    }

    @Test
    void upload_写文件失败不留下视频记录() throws IOException
    {
        stubWork(OWNER);
        when(videoMapper.countByNoPrefix(anyString())).thenReturn(0);
        when(videoMapper.insertVideo(any())).thenAnswer(inv -> {
            ((SysWorkVideo) inv.getArgument(0)).setVideoId(VIDEO_ID);
            return 1;
        });
        when(videoAssetStorage.storeUpload(eq(VIDEO_ID), any()))
                .thenThrow(new IOException("disk full"));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.createUploadedVideo(OWNER, form(WORK_ID), file()));
        assertEquals("视频上传失败，请稍后重试", ex.getMessage());

        verify(videoMapper, never()).updateVideo(any());
        verify(versionMapper, never()).insertVersion(any());
    }
}
