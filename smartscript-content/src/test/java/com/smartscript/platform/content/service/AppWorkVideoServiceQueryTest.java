package com.smartscript.platform.content.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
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
import com.smartscript.platform.content.domain.VisualModel;
import com.smartscript.platform.content.dto.AppWorkVideoCreateDto;
import com.smartscript.platform.content.exception.AiServiceUnavailableException;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.content.mapper.SysWorkChapterMapper;
import com.smartscript.platform.content.mapper.SysWorkReviewRecordMapper;
import com.smartscript.platform.content.mapper.SysWorkStoryboardMapper;
import com.smartscript.platform.content.mapper.SysWorkVideoMapper;
import com.smartscript.platform.content.mapper.SysWorkVideoVersionMapper;
import com.smartscript.platform.content.service.impl.AppWorkVideoServiceImpl;

@ExtendWith(MockitoExtension.class)
class AppWorkVideoServiceQueryTest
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

    private static SysWorkStoryboard storyboard(long storyboardId, String content)
    {
        SysWorkStoryboard s = new SysWorkStoryboard();
        s.setStoryboardId(storyboardId);
        s.setWorkId(3L);
        s.setChapterId(11L);
        s.setChapterTitle("第一章");
        s.setContent(content);
        s.setWordCount(content.length());
        s.setStatus("approved");
        return s;
    }

    private static SysWork work(long authorId)
    {
        SysWork w = new SysWork();
        w.setWorkId(3L);
        w.setAuthorId(authorId);
        w.setTitle("剧本名");
        w.setCover("/profile/cover.jpg");
        w.setSummary("作品简介");
        return w;
    }

    private void stubDetailReads(long videoId, Long storyboardId)
    {
        when(videoMapper.selectVideoRowById(videoId)).thenReturn(Map.of("videoId", videoId));
        when(versionMapper.selectVersionRowsByVideoId(videoId)).thenReturn(List.of());
        when(reviewRecordMapper.selectByTarget("video", videoId)).thenReturn(List.of());
        if (storyboardId != null)
        {
            when(storyboardMapper.selectById(storyboardId)).thenReturn(storyboard(storyboardId, "分镜内容"));
        }
    }

    private void givenOwnWork()
    {
        when(workMapper.selectWorkById(3L)).thenReturn(work(7L));
    }

    private void givenNewVideo(SysWorkStoryboard storyboard)
    {
        when(storyboardMapper.selectById(storyboard.getStoryboardId())).thenReturn(storyboard);
        givenOwnWork();
        when(videoMapper.countByNoPrefix(anyString())).thenReturn(0);
        doAnswer(inv -> {
            ((SysWorkVideo) inv.getArgument(0)).setVideoId(100L);
            return 1;
        }).when(videoMapper).insertVideo(any());
        when(versionMapper.selectMaxVersionNo(100L)).thenReturn(0);
        when(versionMapper.insertVersion(any())).thenAnswer(inv -> {
            ((SysWorkVideoVersion) inv.getArgument(0)).setVersionId(555L);
            return 1;
        });
    }

    @Test
    void create_按单个分镜生成并写v1版本()
    {
        SysWorkStoryboard storyboard = storyboard(9001L, "字".repeat(70));
        givenNewVideo(storyboard);
        when(generationClient.submit(anyString())).thenReturn("task-abc");
        stubDetailReads(100L, null);

        AppWorkVideoCreateDto form = new AppWorkVideoCreateDto();
        form.setStoryboardId(9001L);
        form.setSummary("简介");

        Map<String, Object> result = service.createVideo(7L, form);

        ArgumentCaptor<SysWorkVideo> inserted = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper).insertVideo(inserted.capture());
        assertEquals("draft", inserted.getValue().getStatus());
        assertEquals(7L, inserted.getValue().getOwnerId());
        assertEquals(3L, inserted.getValue().getWorkId());
        assertEquals(9001L, inserted.getValue().getSourceStoryboardId());
        assertEquals(11L, inserted.getValue().getSourceChapterId());
        assertEquals("第一章", inserted.getValue().getTitle());
        assertEquals(20, inserted.getValue().getDurationSeconds());
        String prefix = "VD" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        assertEquals(prefix + "0001", inserted.getValue().getVideoNo());

        ArgumentCaptor<SysWorkVideoVersion> version = ArgumentCaptor.forClass(SysWorkVideoVersion.class);
        verify(versionMapper).insertVersion(version.capture());
        assertEquals(1, version.getValue().getVersionNo());
        assertEquals("按分镜生成", version.getValue().getNote());
        assertTrue(version.getValue().getManifestJson().contains("9001"));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(generationClient).submit(prompt.capture());
        assertTrue(prompt.getValue().contains("第一章"));
        assertTrue(prompt.getValue().contains("字".repeat(70)));
        // 万相只认自然语言提示词，方舟时代的 CLI 参数会污染画面描述
        assertFalse(prompt.getValue().contains("--ratio"));

        ArgumentCaptor<SysWorkVideo> patches = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper, times(2)).updateVideo(patches.capture());
        assertEquals(555L, patches.getAllValues().get(0).getCurrentVersionId());
        assertEquals("queued", patches.getAllValues().get(1).getGenerationStatus());
        assertEquals("task-abc", patches.getAllValues().get(1).getGenerationTaskId());

        assertNotNull(result.get("video"));
        assertNotNull(result.get("storyboard"));
    }

    @Test
    void create_按镜头号只生成该镜并快照()
    {
        SysWorkStoryboard storyboard = storyboard(9001L, "第1集 分镜脚本\n01 特写｜红灯亮起\n02 中景｜沈默抬头");
        givenNewVideo(storyboard);
        when(generationClient.submit(anyString())).thenReturn("task-shot");
        stubDetailReads(100L, null);

        AppWorkVideoCreateDto form = new AppWorkVideoCreateDto();
        form.setStoryboardId(9001L);
        form.setShotNo(2);
        service.createVideo(7L, form);

        ArgumentCaptor<SysWorkVideo> inserted = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper).insertVideo(inserted.capture());
        assertEquals(2, inserted.getValue().getShotNo());
        assertEquals("02 中景｜沈默抬头", inserted.getValue().getShotText());
        assertEquals("第一章·镜头2", inserted.getValue().getTitle());

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(generationClient).submit(prompt.capture());
        assertTrue(prompt.getValue().contains("沈默抬头"));
        assertFalse(prompt.getValue().contains("红灯亮起"));
    }

    @Test
    void create_镜头号越界抛IllegalArgumentException()
    {
        SysWorkStoryboard storyboard = storyboard(9001L, "01 特写｜红灯亮起");
        when(storyboardMapper.selectById(9001L)).thenReturn(storyboard);
        givenOwnWork();
        when(visualModelService.resolveVideoModel(any())).thenReturn(null);

        AppWorkVideoCreateDto form = new AppWorkVideoCreateDto();
        form.setStoryboardId(9001L);
        form.setShotNo(5);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> service.createVideo(7L, form));
        assertTrue(ex.getMessage().contains("超出"));
        verify(videoMapper, never()).insertVideo(any());
    }

    @Test
    void create_自定义标题不覆盖()
    {
        SysWorkStoryboard storyboard = storyboard(9001L, "分镜内容");
        givenNewVideo(storyboard);
        when(generationClient.submit(anyString())).thenReturn("task-abc");
        stubDetailReads(100L, null);

        AppWorkVideoCreateDto form = new AppWorkVideoCreateDto();
        form.setStoryboardId(9001L);
        form.setTitle("  预告  ");

        service.createVideo(7L, form);

        ArgumentCaptor<SysWorkVideo> inserted = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper).insertVideo(inserted.capture());
        assertEquals("预告", inserted.getValue().getTitle());
        assertEquals(5, inserted.getValue().getDurationSeconds());
    }

    @Test
    void create_分镜不存在抛IllegalArgumentException()
    {
        when(storyboardMapper.selectById(9001L)).thenReturn(null);

        AppWorkVideoCreateDto form = new AppWorkVideoCreateDto();
        form.setStoryboardId(9001L);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.createVideo(7L, form));
        assertEquals("分镜不存在", ex.getMessage());
    }

    @Test
    void create_未选择分镜抛IllegalArgumentException()
    {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.createVideo(7L, new AppWorkVideoCreateDto()));
        assertEquals("请选择一个分镜", ex.getMessage());
    }

    @Test
    void create_非本人作品抛SecurityException()
    {
        when(storyboardMapper.selectById(9001L)).thenReturn(storyboard(9001L, "分镜内容"));
        when(workMapper.selectWorkById(3L)).thenReturn(work(99L));

        AppWorkVideoCreateDto form = new AppWorkVideoCreateDto();
        form.setStoryboardId(9001L);

        assertThrows(SecurityException.class, () -> service.createVideo(7L, form));
    }

    @Test
    void create_生成提交失败仍保留记录并标记failed()
    {
        SysWorkStoryboard storyboard = storyboard(9001L, "分镜内容");
        givenNewVideo(storyboard);
        when(generationClient.submit(anyString()))
                .thenThrow(new AiServiceUnavailableException("视频生成服务未配置，请设置 ALIYUN_VIDEO_API_KEY"));
        stubDetailReads(100L, null);

        AppWorkVideoCreateDto form = new AppWorkVideoCreateDto();
        form.setStoryboardId(9001L);

        Map<String, Object> result = service.createVideo(7L, form);

        verify(videoMapper).insertVideo(any());
        ArgumentCaptor<SysWorkVideo> patches = ArgumentCaptor.forClass(SysWorkVideo.class);
        verify(videoMapper, times(2)).updateVideo(patches.capture());
        SysWorkVideo failed = patches.getAllValues().get(1);
        assertEquals("failed", failed.getGenerationStatus());
        assertTrue(failed.getGenerationError().contains("ALIYUN_VIDEO_API_KEY"));
        assertNotNull(result.get("video"));
    }

    @Test
    void create_选择模型时把模型标识与默认尺寸传给生成客户端()
    {
        SysWorkStoryboard storyboard = storyboard(9001L, "分镜内容");
        givenNewVideo(storyboard);
        VisualModel model = new VisualModel();
        model.setModelKey("wanx2.1-t2v-turbo");
        model.setDisplayName("万相 2.1 文生视频 Turbo");
        model.setDefaultSize("832*480");
        when(visualModelService.resolveVideoModel("wanx2.1-t2v-turbo")).thenReturn(model);
        when(generationClient.submit(anyString(), anyString(), anyString(), nullable(Integer.class))).thenReturn("task-model");
        stubDetailReads(100L, null);

        AppWorkVideoCreateDto form = new AppWorkVideoCreateDto();
        form.setStoryboardId(9001L);
        form.setModel("wanx2.1-t2v-turbo");

        service.createVideo(7L, form);

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(generationClient).submit(prompt.capture(), eq("wanx2.1-t2v-turbo"), eq("832*480"),
                isNull(Integer.class));
        assertTrue(prompt.getValue().contains("分镜内容"));

        ArgumentCaptor<SysWorkVideoVersion> version = ArgumentCaptor.forClass(SysWorkVideoVersion.class);
        verify(versionMapper).insertVersion(version.capture());
        assertTrue(version.getValue().getManifestJson().contains("wanx2.1-t2v-turbo"));
    }

    @Test
    void create_模型不可用时直接拒绝且不落库()
    {
        when(storyboardMapper.selectById(9001L)).thenReturn(storyboard(9001L, "分镜内容"));
        givenOwnWork();
        when(visualModelService.resolveVideoModel("gone-model"))
                .thenThrow(new IllegalArgumentException("所选视频模型不可用，请重新选择"));

        AppWorkVideoCreateDto form = new AppWorkVideoCreateDto();
        form.setStoryboardId(9001L);
        form.setModel("gone-model");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.createVideo(7L, form));
        assertEquals("所选视频模型不可用，请重新选择", ex.getMessage());
        verify(videoMapper, never()).insertVideo(any());
        verify(generationClient, never()).submit(anyString(), anyString(), anyString(), nullable(Integer.class));
    }

    @Test
    void listVideoModels_返回视觉模型目录的可选项()
    {
        List<Map<String, Object>> options = List.of(Map.of("modelKey", "wan2.2-t2v-plus"));
        when(visualModelService.listVideoModelOptions()).thenReturn(options);

        assertSame(options, service.listVideoModels());
    }

    @Test
    void list_把关键词与状态原样传给Mapper()
    {
        when(videoMapper.selectVideoRows(7L, "长夜", "draft")).thenReturn(List.of());

        assertTrue(service.listVideos(7L, "长夜", "draft").isEmpty());
        verify(videoMapper).selectVideoRows(7L, "长夜", "draft");
    }

    @Test
    void listCollections_把关键词与状态原样传给Mapper()
    {
        when(videoMapper.selectCollectionRows(7L, "长夜", "producing")).thenReturn(List.of());

        assertTrue(service.listCollections(7L, "长夜", "producing").isEmpty());
        verify(videoMapper).selectCollectionRows(7L, "长夜", "producing");
    }

    @Test
    void stats_无数据时四项都为0()
    {
        when(videoMapper.selectStatistics(7L)).thenReturn(Map.of());

        Map<String, Object> stats = service.videoStatistics(7L);

        assertEquals(0, stats.get("finishedCount"));
        assertEquals(0, stats.get("producingCount"));
        assertEquals(0, stats.get("reviewingCount"));
        assertEquals(0L, stats.get("totalDurationSeconds"));
    }

    @Test
    void detail_非本人抛SecurityException()
    {
        SysWorkVideo video = new SysWorkVideo();
        video.setVideoId(100L);
        video.setOwnerId(99L);
        when(videoMapper.selectVideoById(100L)).thenReturn(video);

        assertThrows(SecurityException.class, () -> service.getVideoDetail(7L, 100L));
    }

    @Test
    void detail_返回视频来源分镜合集版本审核记录与关联剧本()
    {
        SysWorkVideo video = new SysWorkVideo();
        video.setVideoId(100L);
        video.setOwnerId(7L);
        video.setWorkId(3L);
        video.setSourceStoryboardId(9001L);
        when(videoMapper.selectVideoById(100L)).thenReturn(video);
        when(videoMapper.selectVideoRowById(100L)).thenReturn(Map.of("videoId", 100L));
        when(versionMapper.selectVersionRowsByVideoId(100L)).thenReturn(List.of(Map.of("versionNo", 1)));
        when(reviewRecordMapper.selectByTarget("video", 100L)).thenReturn(List.of());
        when(storyboardMapper.selectById(9001L)).thenReturn(storyboard(9001L, "<p>分镜正文</p>"));
        when(workMapper.selectWorkById(3L)).thenReturn(work(7L));

        Map<String, Object> detail = service.getVideoDetail(7L, 100L);

        assertNotNull(detail.get("video"));
        assertNotNull(detail.get("storyboard"));
        @SuppressWarnings("unchecked")
        Map<String, Object> storyboard = (Map<String, Object>) detail.get("storyboard");
        assertEquals(9001L, storyboard.get("storyboardId"));
        assertEquals("第一章", storyboard.get("chapterTitle"));
        assertNotNull(detail.get("collection"));
        assertNotNull(detail.get("versions"));
        assertEquals(List.of(), detail.get("reviewRecords"));
        assertNotNull(detail.get("work"));
    }

    @Test
    void collectionDetail_返回作品视频与统计()
    {
        when(workMapper.selectWorkById(3L)).thenReturn(work(7L));
        when(videoMapper.selectCollectionVideos(3L)).thenReturn(List.of(Map.of("videoId", 100L)));
        when(videoMapper.selectCollectionSummary(3L)).thenReturn(Map.of("videoCount", 2, "readyCount", 1));

        Map<String, Object> detail = service.getCollectionDetail(7L, 3L);

        assertEquals(3L, ((Map<?, ?>) detail.get("work")).get("workId"));
        assertEquals("/profile/cover.jpg", ((Map<?, ?>) detail.get("work")).get("cover"));
        assertEquals("作品简介", ((Map<?, ?>) detail.get("work")).get("summary"));
        assertEquals(1, ((List<?>) detail.get("videos")).size());
        assertEquals(2, ((Map<?, ?>) detail.get("stats")).get("videoCount"));
        assertEquals(1, ((Map<?, ?>) detail.get("stats")).get("readyCount"));
    }

    @Test
    void collectionDetail_存量视频回填到第一镜()
    {
        when(workMapper.selectWorkById(3L)).thenReturn(work(7L));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("videoId", 100L);
        row.put("sourceStoryboardId", 9001L);
        row.put("shotNo", null);
        when(videoMapper.selectCollectionVideos(3L)).thenReturn(List.of(row));
        when(videoMapper.selectCollectionSummary(3L)).thenReturn(Map.of("videoCount", 1));
        when(storyboardMapper.selectById(9001L))
                .thenReturn(storyboard(9001L, "01 特写｜红灯亮起\n02 中景｜沈默抬头"));

        Map<String, Object> detail = service.getCollectionDetail(7L, 3L);

        Map<?, ?> video = (Map<?, ?>) ((List<?>) detail.get("videos")).get(0);
        assertEquals(1, video.get("shotNo"));
        assertEquals("01 特写｜红灯亮起", video.get("shotText"));
        verify(videoMapper).updateShotAssignment(100L, 1, "01 特写｜红灯亮起");
    }

    @Test
    void collectionDetail_非本人作品抛SecurityException()
    {
        when(workMapper.selectWorkById(3L)).thenReturn(work(99L));

        assertThrows(SecurityException.class, () -> service.getCollectionDetail(7L, 3L));
        verify(videoMapper, never()).selectCollectionVideos(anyLong());
    }
}
