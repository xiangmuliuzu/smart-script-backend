package com.smartscript.platform.content.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.smartscript.platform.content.domain.SysTag;
import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.domain.SysWorkChapter;
import com.smartscript.platform.content.domain.SysWorkReviewRecord;
import com.smartscript.platform.content.mapper.AppAiWriteRecordMapper;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.content.mapper.SysTagMapper;
import com.smartscript.platform.content.mapper.SysWorkChapterMapper;
import com.smartscript.platform.content.mapper.SysWorkReviewRecordMapper;
import com.smartscript.platform.content.service.impl.AppUserWorkServiceImpl;

/**
 * A2「作品详情与审核流程」服务层单元测试（云端模型版）。
 *
 * 云端模型：审核状态由 sys_review_record 最新一条 status 推导
 * （无记录=draft / pending|ai_reviewing=reviewing / revision / rejected / approved=published），
 * 提交审核只写审核记录、不修改 sys_work.status。
 */
class AppUserWorkServiceTest
{
    private static final Long OWNER = 1L;
    private static final Long OTHER = 2L;
    private static final Long WORK_ID = 1001L;

    private SysContentWorkMapper workMapper;
    private SysWorkChapterMapper chapterMapper;
    private SysWorkReviewRecordMapper reviewRecordMapper;
    private SysTagMapper tagMapper;
    private AppAiWriteRecordMapper aiRecords;
    private com.smartscript.platform.review.service.AiReviewService aiReviewService;
    private AppUserWorkServiceImpl service;

    @BeforeEach
    void setUp()
    {
        workMapper = mock(SysContentWorkMapper.class);
        chapterMapper = mock(SysWorkChapterMapper.class);
        reviewRecordMapper = mock(SysWorkReviewRecordMapper.class);
        tagMapper = mock(SysTagMapper.class);
        aiRecords = mock(AppAiWriteRecordMapper.class);
        aiReviewService = mock(com.smartscript.platform.review.service.AiReviewService.class);
        service = new AppUserWorkServiceImpl(workMapper, chapterMapper, reviewRecordMapper, tagMapper, aiRecords, aiReviewService,
                mock(com.smartscript.platform.review.service.RiskCheckService.class), null);
    }

    private SysWork workOf()
    {
        SysWork work = new SysWork();
        work.setWorkId(WORK_ID);
        work.setAuthorId(OWNER);
        work.setStatus("on_shelf");
        work.setTitle("测试作品");
        // 上架定价前置：默认给一个有效标价，让既有用例聚焦在审核/权限分支
        work.setPrice(new java.math.BigDecimal("99"));
        return work;
    }

    private SysTag tagOf(int tagId, String tagType)
    {
        SysTag tag = new SysTag();
        tag.setTagId((long) tagId);
        tag.setTagType(tagType);
        tag.setTagName("标签" + tagId);
        return tag;
    }

    /** 带 rejectReason 的作品（平台强制下架场景） */
    private SysWork workOf(String rejectReason)
    {
        SysWork work = workOf();
        work.setRejectReason(rejectReason);
        return work;
    }

    private SysWorkReviewRecord recordOf(String status)
    {
        SysWorkReviewRecord rec = new SysWorkReviewRecord();
        rec.setReviewId(9L);
        rec.setStatus(status);
        return rec;
    }

    @Test
    @DisplayName("作品详情：无审核记录 → 派生状态 draft，返回章节与 latestReview=null")
    void getWorkDetailDraftWhenNoRecord()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(chapterMapper.selectChapterListWithContentByWorkId(WORK_ID)).thenReturn(List.of());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());

        Map<String, Object> result = service.getWorkDetail(OWNER, WORK_ID);

        assertEquals("draft", ((SysWork) result.get("work")).getStatus());
        assertNotNull(result.get("chapters"));
        assertNull(result.get("latestReview"));
    }

    @Test
    void getWorkDetailReturnsDurationAndConfirmedBlueprint()
    {
        SysWork work = workOf();
        work.setDuration(90);
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(work);
        when(aiRecords.selectConfirmedBlueprint(OWNER, WORK_ID)).thenReturn(
                "{\"characters\":[{\"key\":\"c-one\",\"name\":\"阿甲\",\"goal\":\"调查\"}]}");

        Map<String, Object> result = service.getWorkDetail(OWNER, WORK_ID);

        assertEquals(90, ((SysWork) result.get("work")).getDuration());
        assertEquals(Map.of("characters", List.of(Map.of("key", "c-one", "name", "阿甲", "goal", "调查"))),
                result.get("blueprint"));
    }

    @Test
    @DisplayName("作品详情：pending → 派生状态 reviewing")
    void getWorkDetailDerivesReviewingFromPending()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(chapterMapper.selectChapterListWithContentByWorkId(WORK_ID)).thenReturn(List.of());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("pending")));

        Map<String, Object> result = service.getWorkDetail(OWNER, WORK_ID);

        assertEquals("reviewing", ((SysWork) result.get("work")).getStatus());
        assertEquals("pending", ((SysWorkReviewRecord) result.get("latestReview")).getStatus());
    }

    @Test
    @DisplayName("作品详情：ai_reviewing → 派生状态 reviewing")
    void getWorkDetailDerivesReviewingFromAiReviewing()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(chapterMapper.selectChapterListWithContentByWorkId(WORK_ID)).thenReturn(List.of());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("ai_reviewing")));

        Map<String, Object> result = service.getWorkDetail(OWNER, WORK_ID);

        assertEquals("reviewing", ((SysWork) result.get("work")).getStatus());
    }

    @Test
    @DisplayName("作品详情：approved → 派生状态 published")
    void getWorkDetailDerivesPublishedFromApproved()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(chapterMapper.selectChapterListWithContentByWorkId(WORK_ID)).thenReturn(List.of());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("approved")));

        Map<String, Object> result = service.getWorkDetail(OWNER, WORK_ID);

        assertEquals("published", ((SysWork) result.get("work")).getStatus());
    }

    @Test
    @DisplayName("作品详情：revision → 派生状态 revision")
    void getWorkDetailDerivesRevision()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(chapterMapper.selectChapterListWithContentByWorkId(WORK_ID)).thenReturn(List.of());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("revision")));

        Map<String, Object> result = service.getWorkDetail(OWNER, WORK_ID);

        assertEquals("revision", ((SysWork) result.get("work")).getStatus());
    }

    @Test
    @DisplayName("作品详情：非本人作品抛 SecurityException")
    void getWorkDetailRejectsOtherUser()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        assertThrows(SecurityException.class, () -> service.getWorkDetail(OTHER, WORK_ID));
    }

    @Test
    @DisplayName("作品不存在抛 IllegalArgumentException")
    void getWorkDetailRejectsMissingWork()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(null);
        assertThrows(IllegalArgumentException.class, () -> service.getWorkDetail(OWNER, WORK_ID));
    }

    @Test
    @DisplayName("修改基本信息：无审核记录（草稿）允许")
    void updateWorkBaseAllowedInDraft()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        service.updateWorkBase(OWNER, WORK_ID, "新标题", "新简介", null, null, null, null);
        verify(workMapper).updateWorkBaseInfo(any(SysWork.class));
    }

    @Test
    @DisplayName("作品设置保存定价和合作方式，并拒绝无效值")
    void updateWorkBaseValidatesTradeSettings()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        service.updateWorkBase(OWNER, WORK_ID, "标题", "简介", null, null,
                new java.math.BigDecimal("123.45"), "non_exclusive");
        verify(workMapper).updateWorkBaseInfo(argThat(work ->
                new java.math.BigDecimal("123.45").equals(work.getPrice())
                && "non_exclusive".equals(work.getTradeType())));
        for (String price : List.of("-1", "1.001", "10000000000"))
            assertThrows(IllegalArgumentException.class, () -> service.updateWorkBase(
                    OWNER, WORK_ID, "标题", "简介", null, null, new java.math.BigDecimal(price), "exclusive"));
        assertThrows(IllegalArgumentException.class, () -> service.updateWorkBase(
                OWNER, WORK_ID, "标题", "简介", null, null, null, "negotiable"));
        verify(workMapper).updateWorkBaseInfo(any());
    }

    @Test
    @DisplayName("作品设置保存目标读者频道，非法频道拒绝")
    void updateWorkBasePersistsChannel()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        when(workMapper.countEnabledChannel(147)).thenReturn(1);
        service.updateWorkBase(OWNER, WORK_ID, "标题", "简介", null, null, null, null, 147);
        verify(workMapper).updateWorkBaseInfo(argThat(work ->
                Integer.valueOf(147).equals(work.getChannelId())));

        when(workMapper.countEnabledChannel(999)).thenReturn(0);
        assertThrows(IllegalArgumentException.class, () -> service.updateWorkBase(
                OWNER, WORK_ID, "标题", "简介", null, null, null, null, 999));
    }

    @Test
    void updateWorkBaseAcceptsDurationWithoutOtherFields()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        service.updateWorkBase(OWNER, WORK_ID, null, null, null, null, null, null, null, 120);
        verify(workMapper).updateWorkBaseInfo(argThat(work -> Integer.valueOf(120).equals(work.getDuration())));
        assertThrows(IllegalArgumentException.class, () -> service.updateWorkBase(
                OWNER, WORK_ID, null, null, null, null, null, null, null, 0));
        verify(workMapper).updateWorkBaseInfo(any());
    }

    @Test
    @DisplayName("修改基本信息：revision（待修改）允许")
    void updateWorkBaseAllowedInRevision()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("revision")));
        service.updateWorkBase(OWNER, WORK_ID, "新标题", "新简介", null, null, null, null);
        verify(workMapper).updateWorkBaseInfo(any(SysWork.class));
    }

    @Test
    @DisplayName("修改基本信息：pending（审核中）禁止")
    void updateWorkBaseRejectedInPending()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("pending")));
        assertThrows(IllegalStateException.class,
                () -> service.updateWorkBase(OWNER, WORK_ID, "新标题", "新简介", null, null, null, null));
        verify(workMapper, never()).updateWorkBaseInfo(any());
    }

    @Test
    @DisplayName("修改基本信息：approved（已发布）可编辑封面后重新送审")
    void updateWorkBaseAllowedInApproved()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("approved")));
        service.updateWorkBase(OWNER, WORK_ID, "新标题", "新简介", "/profile/upload/cover.png", null, null, null);
        verify(workMapper).updateWorkBaseInfo(argThat(work -> "/profile/upload/cover.png".equals(work.getCover())));
    }

    @Test
    @DisplayName("设置标签：全量覆盖，先清空再批量写入，重复ID去重")
    void updateWorkBaseReplacesTags()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        when(tagMapper.selectTagById(1L)).thenReturn(tagOf(1, "theme"));
        when(tagMapper.selectTagById(3L)).thenReturn(tagOf(3, "theme"));

        service.updateWorkBase(OWNER, WORK_ID, "新标题", "新简介", null, List.of(3, 1, 3), null, null);

        verify(tagMapper).deleteWorkTagByWorkId(WORK_ID);
        // 3 重复出现两次，去重后只写 2 条，避免撞 uk_work_tag(work_id, tag_id)
        verify(tagMapper).batchInsertWorkTag(anyLong(),
                argThat(ids -> ids.size() == 2 && ids.containsAll(List.of(1, 3))), anyString());
        // 标签引用已变化：必须刷新使用数量，保证 use_count 与实际引用接轨
        verify(tagMapper).syncTagUseCount();
    }

    @Test
    @DisplayName("设置标签：空列表表示清空，且不写入新关联")
    void updateWorkBaseClearsTags()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());

        service.updateWorkBase(OWNER, WORK_ID, "新标题", "新简介", null, List.of(), null, null);

        verify(tagMapper).deleteWorkTagByWorkId(WORK_ID);
        verify(tagMapper, never()).batchInsertWorkTag(anyLong(), any(), anyString());
        // 清空后引用数归零：同样要刷新使用数量
        verify(tagMapper).syncTagUseCount();
    }

    @Test
    @DisplayName("设置标签：tagIds 未下发（null）时不动标签")
    void updateWorkBaseSkipsTagsWhenAbsent()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());

        service.updateWorkBase(OWNER, WORK_ID, "新标题", "新简介", null, null, null, null);

        verify(tagMapper, never()).deleteWorkTagByWorkId(anyLong());
        // 标签未变动，不应触发使用数量刷新
        verify(tagMapper, never()).syncTagUseCount();
    }

    @Test
    @DisplayName("设置标签：超过 7 个拒绝，且不产生任何删除")
    void updateWorkBaseRejectsTooManyTags()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());

        assertThrows(IllegalArgumentException.class, () -> service.updateWorkBase(
                OWNER, WORK_ID, "新标题", "新简介", null, List.of(1, 2, 3, 4, 5, 6, 7, 8, 9), null, null));

        verify(tagMapper, never()).deleteWorkTagByWorkId(anyLong());
    }

    @Test
    @DisplayName("设置标签：同一维度超过上限（主分类 2 个）拒绝")
    void updateWorkBaseRejectsTooManyTagsInDimension()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        when(tagMapper.selectTagById(1L)).thenReturn(tagOf(1, "hot"));
        when(tagMapper.selectTagById(2L)).thenReturn(tagOf(2, "hot"));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.updateWorkBase(OWNER, WORK_ID, "新标题", "新简介", null, List.of(1, 2), null, null));
        assertEquals("主分类最多选择 1 个", ex.getMessage());

        verify(tagMapper, never()).deleteWorkTagByWorkId(anyLong());
    }

    @Test
    @DisplayName("新增章节：章节序号从 max+1 递增，字数按非空白字符统计")
    void addChapterIncrementsChapterNoAndCountsWords()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        when(chapterMapper.selectMaxChapterNo(WORK_ID)).thenReturn(3);

        SysWorkChapter created = service.addChapter(OWNER, WORK_ID, "第四章", "这是第四章内容。Hello world!", null, null);

        assertEquals(4, created.getChapterNo());
        assertEquals("这是第四章内容。Helloworld!", created.getContent().replace(" ", ""));
        verify(chapterMapper).insertChapter(any(SysWorkChapter.class));
    }

    @Test
    @DisplayName("新增章节：显式 chapterNo 按该序号新建并落库")
    void addChapterWithExplicitNoInsertsAtThatNo()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());

        SysWorkChapter created = service.addChapter(OWNER, WORK_ID, 7, "第七章", "正文", null, null);

        assertEquals(7, created.getChapterNo());
        verify(chapterMapper).insertChapter(argThat(c -> Integer.valueOf(7).equals(c.getChapterNo())));
        verify(workMapper).refreshWorkAggregates(WORK_ID);
    }

    @Test
    @DisplayName("新增章节：显式 chapterNo 已存在 → 抛异常且不覆盖旧章")
    void addChapterWithExistingNoRejectsWithoutOverwrite()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        SysWorkChapter existing = new SysWorkChapter();
        existing.setChapterId(55L);
        existing.setWorkId(WORK_ID);
        existing.setChapterNo(3);
        existing.setChapterTitle("旧第三章");
        existing.setContent("旧正文");
        when(chapterMapper.selectChapterListByWorkId(any(SysWorkChapter.class))).thenReturn(List.of(existing));
        when(chapterMapper.selectChapterDetail(55L)).thenReturn(existing);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.addChapter(OWNER, WORK_ID, 3, "新第三章", "新正文", null, null));

        assertEquals("章节序号已存在，请刷新后重试", ex.getMessage());
        assertEquals("旧正文", existing.getContent());
        verify(chapterMapper, never()).updateChapter(any());
        verify(chapterMapper, never()).insertChapter(any());
    }

    @Test
    @DisplayName("新增章节：显式 chapterNo <= 0 → 抛 IllegalArgumentException")
    void addChapterRejectsNonPositiveNo()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());

        assertThrows(IllegalArgumentException.class,
                () -> service.addChapter(OWNER, WORK_ID, 0, "零章", "正文", null, null));
        assertThrows(IllegalArgumentException.class,
                () -> service.addChapter(OWNER, WORK_ID, -1, "负章", "正文", null, null));
        verify(chapterMapper, never()).insertChapter(any());
        verify(chapterMapper, never()).updateChapter(any());
    }

    @Test
    @DisplayName("新增章节：不传 chapterNo 时标题含「第1集」也按 max+1 新增，不覆盖第 1 章")
    void addChapterWithoutNoIgnoresEpisodeNoInTitle()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        when(chapterMapper.selectMaxChapterNo(WORK_ID)).thenReturn(1);
        SysWorkChapter first = new SysWorkChapter();
        first.setChapterId(11L);
        first.setWorkId(WORK_ID);
        first.setChapterNo(1);
        first.setChapterTitle("第1集：开头");
        first.setContent("旧第一章");
        when(chapterMapper.selectChapterListByWorkId(any(SysWorkChapter.class))).thenReturn(List.of(first));

        SysWorkChapter created = service.addChapter(OWNER, WORK_ID, "第1集：新的一集", "新正文", null, null);

        assertEquals(2, created.getChapterNo());
        verify(chapterMapper).insertChapter(argThat(c -> Integer.valueOf(2).equals(c.getChapterNo())));
        verify(chapterMapper, never()).updateChapter(any());
        assertEquals("旧第一章", first.getContent());
    }

    @Test
    @DisplayName("生成队列 upsert：同序号已存在时复用覆盖原章，不新增")
    void upsertGeneratedChapterOverwritesSameNo()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        SysWorkChapter existing = new SysWorkChapter();
        existing.setChapterId(55L);
        existing.setWorkId(WORK_ID);
        existing.setChapterNo(4);
        existing.setChapterTitle("第4集：旧标题");
        existing.setContent("旧正文");
        when(chapterMapper.selectChapterListByWorkId(any(SysWorkChapter.class))).thenReturn(List.of(existing));
        when(chapterMapper.selectChapterDetail(55L)).thenReturn(existing);

        service.upsertGeneratedChapter(OWNER, WORK_ID, 4, "第4集：新标题", "新正文", "", "0");

        verify(chapterMapper).updateChapter(argThat(c -> Long.valueOf(55L).equals(c.getChapterId())
                && "第4集：新标题".equals(c.getChapterTitle())
                && "新正文".equals(c.getContent())
                && "1".equals(c.getStatus())));
        verify(chapterMapper, never()).insertChapter(any());
        verify(workMapper).refreshWorkAggregates(WORK_ID);
    }

    @Test
    @DisplayName("生成队列 upsert：无同序号时按指定序号新建")
    void upsertGeneratedChapterInsertsWhenMissing()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        when(chapterMapper.selectChapterListByWorkId(any(SysWorkChapter.class))).thenReturn(List.of());

        service.upsertGeneratedChapter(OWNER, WORK_ID, 4, "第4集：标题", "正文", "", "0");

        verify(chapterMapper).insertChapter(argThat(c -> Integer.valueOf(4).equals(c.getChapterNo())));
        verify(chapterMapper, never()).updateChapter(any());
        verify(workMapper).refreshWorkAggregates(WORK_ID);
    }

    @Test
    @DisplayName("生成队列 upsert：非法集号或审核中作品拒绝写入")
    void upsertGeneratedChapterValidatesNoAndEditableState()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        assertThrows(IllegalArgumentException.class,
                () -> service.upsertGeneratedChapter(OWNER, WORK_ID, 0, "标题", "正文", "", "0"));

        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("pending")));
        assertThrows(IllegalStateException.class,
                () -> service.upsertGeneratedChapter(OWNER, WORK_ID, 1, "标题", "正文", "", "0"));
        verify(chapterMapper, never()).insertChapter(any());
        verify(chapterMapper, never()).updateChapter(any());
    }

    @Test
    @DisplayName("删除章节：非本人作品章节抛 SecurityException")
    void deleteChapterRejectsOtherUser()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        assertThrows(SecurityException.class, () -> service.deleteChapter(OTHER, WORK_ID, 1L));
        verify(chapterMapper, never()).deleteChapterById(anyLong());
    }

    @Test
    @DisplayName("删除章节：章节不属于该作品抛 IllegalArgumentException")
    void deleteChapterRejectsWrongChapter()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        SysWorkChapter otherChapter = new SysWorkChapter();
        otherChapter.setChapterId(55L);
        otherChapter.setWorkId(999L);
        when(chapterMapper.selectChapterDetail(55L)).thenReturn(otherChapter);
        assertThrows(IllegalArgumentException.class, () -> service.deleteChapter(OWNER, WORK_ID, 55L));
        verify(chapterMapper, never()).deleteChapterById(anyLong());
    }

    private void mockReviewChapter(int length)
    {
        SysWorkChapter chapter = new SysWorkChapter();
        chapter.setChapterNo(1);
        chapter.setContent("<p> " + "字".repeat(length) + " </p>");
        when(chapterMapper.selectChapterListWithContentByWorkId(WORK_ID)).thenReturn(List.of(chapter));
    }

    @Test
    @DisplayName("提交审核：去掉标签和空格后只有 99 字时不写入审核记录")
    void submitReviewRejectsShortContentBeforeInsert()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        mockReviewChapter(99);
        assertThrows(IllegalArgumentException.class, () -> service.submitReview(OWNER, WORK_ID));
        verify(reviewRecordMapper, never()).insertRecord(any());
    }

    @Test
    @DisplayName("提交审核：写入 ai_reviewing 审核记录，触发异步AI初审")
    void submitReviewWritesRecordOnly()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.countPendingByWorkId(WORK_ID)).thenReturn(0);
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        when(reviewRecordMapper.countTodayByPrefix(anyString())).thenReturn(2);

        mockReviewChapter(100);
        service.submitReview(OWNER, WORK_ID);

        org.mockito.ArgumentCaptor<SysWorkReviewRecord> captor =
                org.mockito.ArgumentCaptor.forClass(SysWorkReviewRecord.class);
        verify(reviewRecordMapper).insertRecord(captor.capture());
        assertEquals("ai_reviewing", captor.getValue().getStatus());
        assertEquals("ai_reviewing", captor.getValue().getReviewResult());
    }

    @Test
    @DisplayName("提交审核：revision（待修改）可重新提交")
    void submitReviewAllowedFromRevision()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.countPendingByWorkId(WORK_ID)).thenReturn(0);
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("revision")));

        mockReviewChapter(100);
        service.submitReview(OWNER, WORK_ID);

        verify(reviewRecordMapper).insertRecord(any(SysWorkReviewRecord.class));
    }

    @Test
    @DisplayName("提交审核：rejected（已驳回）可重新提交")
    void submitReviewAllowedFromRejected()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.countPendingByWorkId(WORK_ID)).thenReturn(0);
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("rejected")));

        mockReviewChapter(100);
        service.submitReview(OWNER, WORK_ID);

        verify(reviewRecordMapper).insertRecord(any(SysWorkReviewRecord.class));
    }

    @Test
    @DisplayName("提交审核：存在审核中记录时拦截")
    void submitReviewRejectedWhenPendingRecordExists()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.countPendingByWorkId(WORK_ID)).thenReturn(1);
        assertThrows(IllegalStateException.class, () -> service.submitReview(OWNER, WORK_ID));
        verify(reviewRecordMapper, never()).insertRecord(any());
    }

    @Test
    @DisplayName("提交审核：approved（已发布）允许改动后重新送审")
    void submitReviewAllowedWhenApproved()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.countPendingByWorkId(WORK_ID)).thenReturn(0);
        mockReviewChapter(100);
        service.submitReview(OWNER, WORK_ID);
        verify(reviewRecordMapper).insertRecord(argThat(record -> "ai_reviewing".equals(record.getStatus())));
    }

    @Test
    @DisplayName("审核记录：仅本人作品可查询")
    void reviewRecordsRejectsOtherUser()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        assertThrows(SecurityException.class, () -> service.listReviewRecords(OTHER, WORK_ID));
    }

    // ------------------------------------------------------------------
    // 我的作品列表（阶段5新增）
    // ------------------------------------------------------------------

    private SysWork workWith(Long id, String title)
    {
        SysWork work = new SysWork();
        work.setWorkId(id);
        work.setAuthorId(OWNER);
        work.setTitle(title);
        return work;
    }

    private SysWorkReviewRecord recordWith(Long targetId, String status)
    {
        SysWorkReviewRecord rec = new SysWorkReviewRecord();
        rec.setReviewId(targetId);
        rec.setTargetId(targetId);
        rec.setStatus(status);
        return rec;
    }

    @Test
    @DisplayName("作品列表：无审核记录 → 全部派生 draft，status=all 不过滤")
    void listWorksDerivesDraftWhenNoRecord()
    {
        when(workMapper.selectWorkListByAuthor(OWNER))
                .thenReturn(List.of(workWith(101L, "作品A"), workWith(102L, "作品B")));
        when(reviewRecordMapper.selectByWorkIds(any())).thenReturn(List.of());

        List<Map<String, Object>> list = service.listWorks(OWNER, "all", null, null);

        assertEquals(2, list.size());
        assertEquals("draft", list.get(0).get("status"));
        assertEquals("draft", list.get(1).get("status"));
        assertEquals("作品A", list.get(0).get("title"));
    }

    @Test
    @DisplayName("作品列表：按派生状态过滤 reviewing，仅返回审核中作品")
    void listWorksFiltersByStatus()
    {
        when(workMapper.selectWorkListByAuthor(OWNER))
                .thenReturn(List.of(workWith(101L, "草稿作品"), workWith(102L, "审核作品")));
        when(reviewRecordMapper.selectByWorkIds(any()))
                .thenReturn(List.of(recordWith(102L, "pending")));

        List<Map<String, Object>> list = service.listWorks(OWNER, "reviewing", null, null);

        assertEquals(1, list.size());
        assertEquals(102L, list.get(0).get("workId"));
        assertEquals("reviewing", list.get(0).get("status"));
    }

    @Test
    @DisplayName("作品列表：approved 记录 → published；空作品集合返回空列表")
    void listWorksPublishedAndEmpty()
    {
        when(workMapper.selectWorkListByAuthor(OWNER))
                .thenReturn(List.of(workWith(103L, "已上架作品")));
        when(reviewRecordMapper.selectByWorkIds(any()))
                .thenReturn(List.of(recordWith(103L, "approved")));

        List<Map<String, Object>> published = service.listWorks(OWNER, "published", null, null);
        assertEquals(1, published.size());
        assertEquals("published", published.get(0).get("status"));

        when(workMapper.selectWorkListByAuthor(OWNER)).thenReturn(List.of());
        assertEquals(0, service.listWorks(OWNER, "all", null, null).size());
    }

    // ------------------------------------------------------------------
    // 上下架与章节两态（作品生命周期重构）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("下架：作者申请下架无前置条件，写入 off_shelf")
    void changeShelfStatusOffShelfSuccess()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("approved")));

        service.changeShelfStatus(OWNER, WORK_ID, "off_shelf");

        verify(workMapper).updateWorkStatus(argThat(w -> "off_shelf".equals(w.getStatus())));
    }

    @Test
    @DisplayName("重新上架：最新审核 approved 且无违规原因，写入 on_shelf")
    void changeShelfStatusOnShelfSuccess()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("approved")));

        service.changeShelfStatus(OWNER, WORK_ID, "on_shelf");

        verify(workMapper).updateWorkStatus(argThat(w -> "on_shelf".equals(w.getStatus())));
    }

    @Test
    @DisplayName("重新上架：平台强制下架（reject_reason 非空）→ IllegalStateException 且不写库")
    void changeShelfStatusOnShelfBlockedByRejectReason()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf("违规内容"));

        assertThrows(IllegalStateException.class, () -> service.changeShelfStatus(OWNER, WORK_ID, "on_shelf"));
        verify(workMapper, never()).updateWorkStatus(any());
    }

    @Test
    @DisplayName("重新上架：最新审核非 approved → IllegalStateException 且不写库")
    void changeShelfStatusOnShelfBlockedWhenNotApproved()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("pending")));

        assertThrows(IllegalStateException.class, () -> service.changeShelfStatus(OWNER, WORK_ID, "on_shelf"));
        verify(workMapper, never()).updateWorkStatus(any());
    }

    @Test
    @DisplayName("上下架：非法 status 参数 → IllegalArgumentException 且不写库")
    void changeShelfStatusRejectsIllegalStatus()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());

        assertThrows(IllegalArgumentException.class, () -> service.changeShelfStatus(OWNER, WORK_ID, "draft"));
        verify(workMapper, never()).updateWorkStatus(any());
    }

    @Test
    @DisplayName("上架：未登记版权且无标价 → IllegalArgumentException 且不写库")
    void changeShelfStatusOnShelfBlockedWithoutBasePrice()
    {
        SysWork work = workOf();
        work.setPrice(null);
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(work);
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("approved")));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.changeShelfStatus(OWNER, WORK_ID, "on_shelf"));
        assertEquals("该作品尚未登记版权，上架前请先设置标价", error.getMessage());
        verify(workMapper, never()).updateWorkStatus(any());
    }

    @Test
    @DisplayName("上架：已登记版权但合作方式标价为 0 → IllegalArgumentException 且不写库")
    void changeShelfStatusOnShelfBlockedWhenTierPriceMissing()
    {
        SysWork work = workOf();
        work.setCopyrightRegistrationStatus("registered");
        work.setPriceNonExclusive(java.math.BigDecimal.ZERO);
        work.setPriceExclusive(new java.math.BigDecimal("899"));
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(work);
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("approved")));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.changeShelfStatus(OWNER, WORK_ID, "on_shelf"));
        assertEquals("已登记版权的作品上架前须设置「非独家授权」的标价", error.getMessage());
        verify(workMapper, never()).updateWorkStatus(any());
    }

    @Test
    @DisplayName("上架：已登记版权且合作方式标价齐全 → 写入 on_shelf")
    void changeShelfStatusOnShelfAllowedWhenTiersPriced()
    {
        SysWork work = workOf();
        work.setCopyrightRegistrationStatus("registered");
        work.setPriceNonExclusive(new java.math.BigDecimal("499"));
        work.setPriceExclusive(new java.math.BigDecimal("899"));
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(work);
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("approved")));

        service.changeShelfStatus(OWNER, WORK_ID, "on_shelf");

        verify(workMapper).updateWorkStatus(argThat(w -> "on_shelf".equals(w.getStatus())));
    }

    @Test
    @DisplayName("新增章节：默认 status='1'（草稿，仅作者可见）")
    void addChapterDefaultsToDraftStatus()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        when(chapterMapper.selectMaxChapterNo(WORK_ID)).thenReturn(0);
        when(chapterMapper.insertChapter(any(SysWorkChapter.class))).thenReturn(1);

        service.addChapter(OWNER, WORK_ID, "第一章", "内容", null, null);

        verify(chapterMapper).insertChapter(argThat(c -> "1".equals(c.getStatus()) && "0".equals(c.getIsFree())));
    }

    @Test
    void creatingChapterCannotMakeItTrial()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        SysWorkChapter created = service.addChapter(OWNER, WORK_ID, "试读章节", "正文", null, "1");
        assertEquals("0", created.getIsFree());
        assertEquals("1", created.getStatus());
    }

    @Test
    void trialToggleChangesOnlyTheFlagAndRejectsUnapprovedChapter()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("approved")));
        SysWorkChapter chapter = new SysWorkChapter();
        chapter.setChapterId(55L);
        chapter.setWorkId(WORK_ID);
        chapter.setContent("原正文");
        when(chapterMapper.selectChapterDetail(55L)).thenReturn(chapter);
        assertThrows(IllegalStateException.class, () -> service.updateChapter(OWNER, WORK_ID, 55L, null, null, null, "1"));
        when(chapterMapper.setApprovedChapterTrial(55L, WORK_ID, "1", String.valueOf(OWNER))).thenReturn(1);
        service.updateChapter(OWNER, WORK_ID, 55L, null, null, null, "1");
        verify(chapterMapper, never()).updateChapter(any());
        verify(workMapper, never()).refreshWorkAggregates(any());
        service.updateChapter(OWNER, WORK_ID, 55L, null, "已修改的正文", null, "1");
        verify(chapterMapper).updateChapter(argThat(c -> "1".equals(c.getStatus())
                && "0".equals(c.getIsFree()) && "已修改的正文".equals(c.getContent())));
    }

    @Test
    void trialFlagRejectsInvalidValuesAndUnauthorizedOrReviewingChanges()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(workOf());
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of());
        SysWorkChapter chapter = new SysWorkChapter();
        chapter.setChapterId(55L);
        chapter.setWorkId(WORK_ID);
        when(chapterMapper.selectChapterDetail(55L)).thenReturn(chapter);

        assertThrows(IllegalArgumentException.class, () -> service.addChapter(OWNER, WORK_ID, "标题", "正文", null, "true"));
        assertThrows(IllegalArgumentException.class, () -> service.updateChapter(OWNER, WORK_ID, 55L, null, null, null, "2"));
        assertThrows(SecurityException.class, () -> service.updateChapter(OTHER, WORK_ID, 55L, null, null, null, "1"));
        when(reviewRecordMapper.selectByWorkId(WORK_ID)).thenReturn(List.of(recordOf("pending")));
        assertThrows(IllegalStateException.class, () -> service.updateChapter(OWNER, WORK_ID, 55L, null, null, null, "1"));
        verify(chapterMapper, never()).insertChapter(any());
        verify(chapterMapper, never()).updateChapter(any());
    }
}
