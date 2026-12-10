package com.smartscript.platform.content.service.impl;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.domain.SysWorkChapter;
import com.smartscript.platform.content.domain.ScriptDocument;
import com.smartscript.platform.content.dto.AppAuthorChapterItem;
import com.smartscript.platform.content.dto.AppChapterCreateRequest;
import com.smartscript.platform.content.dto.AppChapterUpdateRequest;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.content.mapper.SysWorkChapterMapper;
import com.smartscript.platform.content.mapper.SysWorkReviewRecordMapper;
import com.smartscript.platform.content.service.IAppChapterAuthorService;
import com.smartscript.platform.content.util.ChapterTrialAccess;
import com.smartscript.platform.content.util.WorkStatusDeriver;
import com.smartscript.platform.identity.IdentityProvider;

/**
 * App 章节编辑 服务实现（接口文档无章节 CRUD 规格，按模块约定补齐）
 *
 * 依据：云端 script_platform_dev 库 sys_work_chapter / sys_work 表。
 *
 * 反推处理点：
 * 1. 归属以「章节所属作品的 author_id」判定（章节表无 author_id 列）；
 *    作品不存在/已删除按 404，他人作品按 403（本批章节编辑的既定约定）。
 * 2. word_count 由后端按 content 字符长度计算，不接收入参；content 为空时记 0。
 * 3. chapter_no 作品内唯一：前置 countChapterNo 校验（重复 400），并发竞态由唯一键兜底。
 * 4. 新章为草稿，审核通过后才允许设置试读。章节标题或正文修改后回到草稿。
 * 5. 新增/更新均落若依审计列 create_by/update_by = 当前用户ID 字符串。
 * 6. 章节增删改后回写作品聚合列 word_count/episode_count（冗余统计列，
 *    全项目无其它写入方，不回写则作品恒显示 0 字 / 0 章）。
 *
 * @author xiangsipeng
 */
@Service
public class AppChapterAuthorServiceImpl implements IAppChapterAuthorService
{
    /** 是否免费默认值（不免费） */
    private static final String DEFAULT_IS_FREE = "0";

    /** 章节状态默认值（1=草稿，仅作者可见） */
    private static final String DEFAULT_STATUS = WorkStatusDeriver.CHAPTER_DRAFT;

    @Autowired
    private SysWorkChapterMapper chapterMapper;

    @Autowired
    private SysContentWorkMapper workMapper;

    @Autowired
    private SysWorkReviewRecordMapper reviewRecordMapper;

    @Autowired
    private IdentityProvider identityProvider;

    @Override
    public int resolveWorkAccess(Long workId)
    {
        Long userId = identityProvider.currentUserId();
        if (workId == null || userId == null)
        {
            return ACCESS_NOT_FOUND;
        }
        // selectWorkById 固定过滤 is_deleted=0：已删除作品按不存在处理
        SysWork work = workMapper.selectWorkById(workId);
        if (work == null)
        {
            return ACCESS_NOT_FOUND;
        }
        return Objects.equals(work.getAuthorId(), userId) ? ACCESS_GRANTED : ACCESS_DENIED;
    }

    @Override
    public int resolveChapterAccess(Long chapterId)
    {
        if (chapterId == null)
        {
            return ACCESS_NOT_FOUND;
        }
        SysWorkChapter chapter = chapterMapper.selectChapterMeta(chapterId);
        if (chapter == null)
        {
            return ACCESS_NOT_FOUND;
        }
        return resolveWorkAccess(chapter.getWorkId());
    }

    @Override
    public boolean chapterNoExists(Long workId, Integer chapterNo)
    {
        if (workId == null || chapterNo == null)
        {
            return false;
        }
        return chapterMapper.countChapterNo(workId, chapterNo) > 0;
    }

    @Override
    public List<AppAuthorChapterItem> listAuthorChapters(Long workId)
    {
        List<AppAuthorChapterItem> items = new ArrayList<>();
        if (workId == null)
        {
            return items;
        }
        // status 不传 = 不过滤：作者需看到隐藏章节以便恢复
        SysWorkChapter query = new SysWorkChapter();
        query.setWorkId(workId);
        for (SysWorkChapter row : chapterMapper.selectChapterListByWorkId(query))
        {
            AppAuthorChapterItem item = new AppAuthorChapterItem();
            item.setChapterId(row.getChapterId());
            item.setChapterNo(row.getChapterNo());
            item.setChapterTitle(row.getChapterTitle());
            item.setWordCount(row.getWordCount());
            item.setSummary(row.getSummary());
            item.setIsFree("1".equals(row.getIsFree()) ? "1" : "0");
            item.setStatus(row.getStatus());
            items.add(item);
        }
        return items;
    }

    @Override
    @Transactional
    public Long createChapter(Long workId, AppChapterCreateRequest request)
    {
        Long userId = identityProvider.currentUserId();
        requireEditable(workId);
        SysWorkChapter chapter = new SysWorkChapter();
        chapter.setWorkId(workId);
        chapter.setChapterNo(request.getChapterNo());
        chapter.setChapterTitle(request.getChapterTitle());
        // content 列为 NOT NULL 且无默认值：未写正文的新章也必须落空串，不能落 null
        chapter.setContent(request.getContent() == null ? "" : request.getContent());
        chapter.setWordCount(countWords(request.getContent()));
        chapter.setSummary(clipSummary(request.getSummary()));
        chapter.setIsFree(DEFAULT_IS_FREE);
        chapter.setStatus(DEFAULT_STATUS);
        chapter.setCreateBy(userId == null ? null : String.valueOf(userId));
        if (chapterMapper.insertChapter(chapter) <= 0)
        {
            return null;
        }
        // 新章节已入库，回写作品 aggregate 列（本次 workId 由入参直接给出）
        workMapper.refreshWorkAggregates(workId);
        return chapter.getChapterId();
    }

    @Override
    @Transactional
    public boolean updateChapter(Long chapterId, AppChapterUpdateRequest request)
    {
        Long userId = identityProvider.currentUserId();
        // 章节表无 author_id，作品ID 需由章节元信息反查，供回写作品聚合列使用
        SysWorkChapter meta = chapterMapper.selectChapterMeta(chapterId);
        if (meta == null)
        {
            return false;
        }
        requireEditable(meta.getWorkId());
        SysWorkChapter previous = request.getContent() == null ? meta : chapterMapper.selectChapterDetail(chapterId);
        if (previous == null)
        {
            return false;
        }
        boolean contentChanged = (request.getChapterTitle() != null
                && !Objects.equals(request.getChapterTitle(), previous.getChapterTitle()))
                || (request.getContent() != null
                && !Objects.equals(request.getContent(), previous.getStorageContent()));
        if (!contentChanged && request.getIsFree() != null
                && (request.getChapterTitle() == null && request.getContent() == null
                    || !Objects.equals(request.getIsFree(), meta.getIsFree())))
        {
            if (chapterMapper.setApprovedChapterTrial(chapterId, meta.getWorkId(), request.getIsFree(), String.valueOf(userId)) == 0)
            {
                throw new IllegalStateException("章节审核通过后才能设置试读，请刷新后重试");
            }
            if (request.getSummary() == null)
            {
                return true;
            }
        }
        if (!contentChanged && request.getSummary() == null)
        {
            return true;
        }
        SysWorkChapter update = new SysWorkChapter();
        update.setChapterId(chapterId);
        update.setChapterTitle(request.getChapterTitle());
        update.setContent(request.getContent());
        update.setSummary(clipSummary(request.getSummary()));
        // 仅在更新正文时重算字数；只改标题/状态时保留原 word_count
        if (request.getContent() != null)
        {
            update.setWordCount(countWords(request.getContent()));
        }
        if (contentChanged)
        {
            update.setStatus(WorkStatusDeriver.CHAPTER_DRAFT);
            update.setIsFree(ChapterTrialAccess.EXPLICITLY_CLOSED.equals(meta.getIsFree())
                    ? ChapterTrialAccess.EXPLICITLY_CLOSED : DEFAULT_IS_FREE);
        }
        update.setUpdateBy(userId == null ? null : String.valueOf(userId));
        if (chapterMapper.updateChapter(update) <= 0)
        {
            return false;
        }
        refreshWorkAggregates(meta);
        return true;
    }

    private void requireEditable(Long workId)
    {
        if (reviewRecordMapper.countPendingByWorkId(workId) > 0)
        {
            throw new IllegalStateException("作品正在审核中，不允许编辑");
        }
    }

    @Override
    @Transactional
    public boolean deleteChapter(Long chapterId)
    {
        SysWorkChapter meta = chapterMapper.selectChapterMeta(chapterId);
        if (meta == null)
        {
            return false;
        }
        requireEditable(meta.getWorkId());
        if (chapterMapper.deleteChapter(chapterId) <= 0)
        {
            return false;
        }
        refreshWorkAggregates(meta);
        return true;
    }

    /** 章节变更后回写所属作品的聚合列；meta 为空（章节不存在）时不回写 */
    private void refreshWorkAggregates(SysWorkChapter meta)
    {
        if (meta != null)
        {
            workMapper.refreshWorkAggregates(meta.getWorkId());
        }
    }

    /** 摘要落库前截断到 500 字符（列 varchar(500)）；空白按 null 处理 */
    private static String clipSummary(String summary)
    {
        if (summary == null)
        {
            return null;
        }
        String trimmed = summary.trim();
        if (trimmed.isEmpty())
        {
            return null;
        }
        return trimmed.length() > 500 ? trimmed.substring(0, 500) : trimmed;
    }

    /** 按内容字符长度计算字数（null/空记为 0） */
    private static int countWords(String content)
    {
        if (ScriptDocument.isFormatted(content))
        {
            return (int) ScriptDocument.text(content).chars()
                    .filter(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c)).count();
        }
        return content == null ? 0 : content.length();
    }
}
