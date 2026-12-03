package com.smartscript.platform.content.service.impl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartscript.platform.content.domain.SysWorkChapter;
import com.smartscript.platform.content.domain.SysWorkLedger;
import com.smartscript.platform.content.domain.WorkGenEpisode;
import com.smartscript.platform.content.domain.WorkGenJob;
import com.smartscript.platform.content.dto.AppAiWriteRequest;
import com.smartscript.platform.content.dto.AppAiWriteResult;
import com.smartscript.platform.content.exception.AiQuotaInsufficientException;
import com.smartscript.platform.content.mapper.WorkGenJobMapper;
import com.smartscript.platform.content.service.IAppUserWorkService;
import com.smartscript.platform.content.service.IAppWorkLedgerService;
import com.smartscript.platform.content.service.IAiWriteService;
import com.smartscript.platform.content.service.AiPromptService;
import com.smartscript.platform.content.service.IWorkGenJobService;
import com.smartscript.platform.content.service.IWorkTimelineService;
import com.smartscript.platform.content.service.WorkGenPromptSupport;
import com.smartscript.platform.content.service.WorkGenConsistencySupport;
import com.smartscript.platform.content.service.WorkStateBoardSupport;
import com.smartscript.platform.identity.BackgroundIdentity;

/**
 * 作品批量生成队列实现。
 *
 * 执行链路（每集）：读最新台账与上一集正文 → 组装承接提示词 → 调 AI 写正文 →
 * 去重/控字数 → 立即落库成章节 → 生成本章摘要并合并台账 → 回写进度。
 *
 * 异步线程没有 HTTP 请求上下文，这里显式绑定 App 身份，
 * 否则 AiWriteServiceImpl 内部的 identityProvider 取不到 userId（配额与归属校验都会失败）。
 *
 * @author smartscript
 */
@Service
public class WorkGenJobServiceImpl implements IWorkGenJobService
{
    private static final Logger log = LoggerFactory.getLogger(WorkGenJobServiceImpl.class);

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 单集最多尝试次数（首次 + 重试 1 次） */
    private static final int MAX_ATTEMPTS = 2;

    /** 单次队列最多集数：50 集（与起稿一键生成、大纲集数上限同口径） */
    private static final int MAX_EPISODES = 50;

    /** 生成正文的最短可接受长度 */
    private static final int MIN_BODY = 50;

    /** 硬事实冲突后的补写次数（只重写该集，不重跑队列） */
    private static final int CONSISTENCY_RETRY = 1;

    /** 验收判 fail 且属承接类问题时的回灌重写次数（队列无人值守，只重写这一集） */
    private static final int REVIEW_REWRITE = 1;

    @Autowired
    private WorkGenJobMapper jobMapper;

    @Autowired
    private IAppUserWorkService workService;

    @Autowired
    private IAiWriteService aiWriteService;

    @Autowired
    private IAppWorkLedgerService ledgerService;

    @Autowired
    private IWorkTimelineService timelineService;

    /** 章节级人物/物品/关系整理（批量生成落库后补齐章节资料）。 */
    @Autowired
    private ChapterDraftService chapterDraftService;

    /** 提示词配置（管理端可编辑；null 时回落内置默认）。 */
    @Autowired(required = false)
    private AiPromptService promptService;

    @Autowired
    @Qualifier("threadPoolTaskExecutor")
    private ThreadPoolTaskExecutor executor;

    @Override
    public WorkGenJob create(Long userId, Long workId, WorkGenJob request)
    {
        if (userId == null || workId == null || request == null)
        {
            throw new IllegalArgumentException("缺少作品或任务参数");
        }
        WorkGenJob running = jobMapper.selectRunningByWorkId(workId);
        if (running != null)
        {
            throw new IllegalStateException("该作品已有生成任务在执行（任务 " + running.getJobId() + "）");
        }
        List<WorkGenEpisode> episodes = normalize(request.getEpisodes());
        if (episodes.isEmpty())
        {
            throw new IllegalArgumentException("待生成集列表不能为空");
        }
        if (episodes.size() > MAX_EPISODES)
        {
            throw new IllegalArgumentException("一次最多生成 " + MAX_EPISODES + " 集，请分批提交");
        }
        recordStyleLock(userId, workId, episodes);
        WorkGenJob job = new WorkGenJob();
        job.setWorkId(workId);
        job.setUserId(userId);
        job.setStatus(WorkGenJob.STATUS_QUEUED);
        job.setTotal(episodes.size());
        job.setDoneCount(0);
        job.setOutline(WorkGenPromptSupport.normalizeOutlineScript(request.getOutline()));
        job.setCharacters(request.getCharacters());
        job.setRoster(request.getRoster());
        job.setGenre(request.getGenre());
        job.setUserPrompt(request.getUserPrompt());
        job.setModel(request.getModel());
        job.setEpisodes(writeEpisodes(episodes));
        jobMapper.insertJob(job);
        start(workId, job.getJobId());
        return job;
    }

    /**
     * 续写开始前先「定文体」：从已落库正文（AI 创作写的那几集）判定文体，写进台账 styleGuide，
     * 后续每集提示词再按它强制注入，避免同一部作品前半散文、后半剧本。
     */
    private void recordStyleLock(Long userId, Long workId, List<WorkGenEpisode> episodes)
    {
        int firstNo = Integer.MAX_VALUE;
        for (WorkGenEpisode episode : episodes)
        {
            if (episode != null && episode.getNo() > 0)
            {
                firstNo = Math.min(firstNo, episode.getNo());
            }
        }
        if (firstNo == Integer.MAX_VALUE)
        {
            return;
        }
        try
        {
            List<SysWorkChapter> chapters = workService.listChapters(userId, workId);
            String profile = WorkGenPromptSupport.detectStyle(chapters, firstNo);
            if (profile.isEmpty())
            {
                return;
            }
            SysWorkLedger ledger = ledgerService.getLedger(workId);
            if (ledger == null)
            {
                return;
            }
            StringBuilder base = new StringBuilder();
            String style = ledger.getStyleGuide() == null ? "" : ledger.getStyleGuide();
            for (String line : style.split("\\n"))
            {
                if (line.trim().isEmpty() || line.startsWith("【文体锁定】"))
                {
                    continue;
                }
                if (base.length() > 0)
                {
                    base.append('\n');
                }
                base.append(line);
            }
            if (base.length() > 0)
            {
                base.append('\n');
            }
            base.append("【文体锁定】").append(profile);
            ledger.setStyleGuide(base.toString());
            ledgerService.saveLedger(workId, ledger);
            log.info("文体锁定已记录 workId={}：{}", workId, profile);
        }
        catch (Exception e)
        {
            log.warn("文体锁定记录失败 workId={}：{}", workId, e.getMessage());
        }
    }

    @Override
    public WorkGenJob get(Long workId, Long jobId)
    {
        return jobMapper.selectByJobId(workId, jobId);
    }

    @Override
    public WorkGenJob latest(Long workId)
    {
        return jobMapper.selectLatestByWorkId(workId);
    }

    @Override
    public WorkGenJob latestActive(Long userId)
    {
        return jobMapper.selectLatestActiveByUserId(userId);
    }

    @Override
    public WorkGenJob resume(Long userId, Long workId, Long jobId)
    {
        WorkGenJob job = jobMapper.selectByJobId(workId, jobId);
        if (job == null)
        {
            throw new IllegalArgumentException("任务不存在");
        }
        if (WorkGenJob.STATUS_RUNNING.equals(job.getStatus())
                || WorkGenJob.STATUS_QUEUED.equals(job.getStatus()))
        {
            return job;
        }
        List<WorkGenEpisode> episodes = parseEpisodes(job.getEpisodes());
        for (WorkGenEpisode episode : episodes)
        {
            if (WorkGenEpisode.STATUS_FAILED.equals(episode.getStatus())
                    || WorkGenEpisode.STATUS_RUNNING.equals(episode.getStatus()))
            {
                episode.setStatus(WorkGenEpisode.STATUS_PENDING);
                episode.setAttempts(0);
                episode.setError(null);
            }
        }
        job.setStatus(WorkGenJob.STATUS_RUNNING);
        job.setEpisodes(writeEpisodes(episodes));
        job.setLastError(null);
        jobMapper.updateProgress(job);
        start(workId, jobId);
        return job;
    }

    @Override
    public WorkGenJob cancel(Long workId, Long jobId)
    {
        WorkGenJob job = jobMapper.selectByJobId(workId, jobId);
        if (job == null)
        {
            throw new IllegalArgumentException("任务不存在");
        }
        if (!WorkGenJob.STATUS_SUCCEEDED.equals(job.getStatus())
                && !WorkGenJob.STATUS_CANCELLED.equals(job.getStatus()))
        {
            job.setStatus(WorkGenJob.STATUS_CANCELLED);
            job.setLastError("已取消");
            jobMapper.updateProgress(job);
        }
        return job;
    }

    @Override
    public List<WorkGenEpisode> parseEpisodes(String json)
    {
        if (json == null || json.isBlank())
        {
            return new ArrayList<>();
        }
        try
        {
            return JSON.readValue(json, JSON.getTypeFactory().constructCollectionType(List.class, WorkGenEpisode.class));
        }
        catch (Exception e)
        {
            log.warn("解析生成队列失败：{}", e.getMessage());
            return new ArrayList<>();
        }
    }

    @Override
    public String writeEpisodes(List<WorkGenEpisode> episodes)
    {
        try
        {
            return JSON.writeValueAsString(episodes);
        }
        catch (Exception e)
        {
            throw new IllegalStateException("序列化生成队列失败");
        }
    }

    /** 提交到线程池（不阻塞 HTTP 请求）。 */
    private void start(Long workId, Long jobId)
    {
        executor.execute(() -> run(workId, jobId));
    }

    /** 任务主循环。 */
    private void run(Long workId, Long jobId)
    {
        WorkGenJob job = jobMapper.selectByJobId(workId, jobId);
        if (job == null)
        {
            return;
        }
        bindIdentity(job.getUserId());
        try
        {
            job.setStatus(WorkGenJob.STATUS_RUNNING);
            jobMapper.updateProgress(job);
            bootstrap(job);
            loop(job);
        }
        catch (Exception e)
        {
            log.warn("生成任务异常中止 jobId={}：{}", jobId, e.getMessage());
            job.setStatus(WorkGenJob.STATUS_PAUSED);
            job.setLastError(clip(e.getMessage(), 900));
            jobMapper.updateProgress(job);
        }
        finally
        {
            BackgroundIdentity.clear();
        }
    }

    /** 逐集执行，每集前后都从库里读一次状态（取消/续跑即时生效）。 */
    private void loop(WorkGenJob job)
    {
        while (true)
        {
            WorkGenJob latest = jobMapper.selectByJobId(job.getWorkId(), job.getJobId());
            if (latest == null || WorkGenJob.STATUS_CANCELLED.equals(latest.getStatus()))
            {
                return;
            }
            List<WorkGenEpisode> episodes = parseEpisodes(latest.getEpisodes());
            WorkGenEpisode next = null;
            for (WorkGenEpisode episode : episodes)
            {
                if (!WorkGenEpisode.STATUS_SUCCEEDED.equals(episode.getStatus()))
                {
                    next = episode;
                    break;
                }
            }
            if (next == null)
            {
                latest.setStatus(WorkGenJob.STATUS_SUCCEEDED);
                latest.setDoneCount(episodes.size());
                latest.setCurrentNo(null);
                latest.setCurrentTitle(null);
                latest.setLastError(null);
                latest.setEpisodes(writeEpisodes(episodes));
                jobMapper.updateProgress(latest);
                return;
            }

            latest.setCurrentNo(next.getNo());
            latest.setCurrentTitle(next.getTitle());
            next.setStatus(WorkGenEpisode.STATUS_RUNNING);
            latest.setEpisodes(writeEpisodes(episodes));
            jobMapper.updateProgress(latest);

            Exception failure = null;
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++)
            {
                try
                {
                    executeEpisode(latest, next);
                    next.setStatus(WorkGenEpisode.STATUS_SUCCEEDED);
                    next.setAttempts(attempt);
                    failure = null;
                    break;
                }
                catch (Exception e)
                {
                    failure = e;
                    next.setAttempts(attempt);
                    log.warn("第{}集生成失败（第{}次）jobId={}：{}", next.getNo(), attempt, job.getJobId(), e.getMessage());
                    // 积分不足不是网络抖动，重试只会继续白烧 token：立即停下等用户充值。
                    if (isQuotaFailure(e))
                    {
                        break;
                    }
                }
            }

            if (failure != null)
            {
                next.setStatus(WorkGenEpisode.STATUS_FAILED);
                next.setError(clip(failure.getMessage(), 300));
                latest.setStatus(WorkGenJob.STATUS_PAUSED);
                latest.setLastError(clip("第" + next.getNo() + "集失败：" + failure.getMessage(), 900));
            }
            latest.setDoneCount(countDone(episodes));
            latest.setEpisodes(writeEpisodes(episodes));
            jobMapper.updateProgress(latest);
            if (failure != null)
            {
                return;
            }
        }
    }

    /** 生成并落库一集。 */
    private void executeEpisode(WorkGenJob job, WorkGenEpisode episode) throws Exception
    {
        Long userId = job.getUserId();
        Long workId = job.getWorkId();
        List<SysWorkChapter> chapters = workService.listChapters(userId, workId);
        SysWorkLedger ledger = ledgerService.getLedger(workId);
        List<Map<String, Object>> volumes = aiWriteService.listVolumes(workId);
        SysWorkChapter prevChapter = WorkGenPromptSupport.previousChapter(chapters, episode.getNo());
        String prevTail = prevChapter == null ? "" : WorkGenPromptSupport.chapterTail(prevChapter.getContent(), 500);

        String prompt = WorkGenPromptSupport.buildEpisodePrompt(job, episode, ledger, chapters, volumes,
                timelineService.promptBlock(workId, episode.getNo()), promptService);
        AppAiWriteResult result = callWrite(job, prompt);
        String text = result == null ? "" : result.getContent();

        // 触达单次输出上限时自动续写一次（队列无人值守，不弹确认框）。
        if (result != null && result.isTruncated() && text != null && !text.isBlank())
        {
            String continuation = WorkGenPromptSupport.buildContinuation(text, job, episode, ledger, promptService);
            AppAiWriteResult more = callWrite(job, continuation);
            if (more != null && more.getContent() != null)
            {
                text = text + WorkGenPromptSupport.stripRepeatedHead(more.getContent(), text);
            }
        }

        // 末尾停在半句（尤其是一句「某人：」没说完）时必须补完，否则下一集会从一句没说的话接起。
        text = completeTail(job, episode, ledger, text);

        text = cleanEpisode(text, prevTail);
        if (text.length() < MIN_BODY)
        {
            throw new IllegalStateException("AI 未返回可用正文");
        }

        // 硬事实守卫：只重写有冲突的这一集，不重跑队列；最多补写一次，避免无人值守时无限烧 token。
        List<String> conflicts = WorkGenConsistencySupport.check(text, ledger, episode.getNo());
        if (!conflicts.isEmpty())
        {
            log.warn("第{}集硬事实冲突 workId={}：{}", episode.getNo(), workId, conflicts);
        }
        for (int retry = 0; retry < CONSISTENCY_RETRY && !conflicts.isEmpty(); retry++)
        {
            String retryPrompt = prompt
                    + "\n\n【上一版与硬事实清单冲突，必须改正后重写】\n- " + String.join("\n- ", conflicts)
                    + "\n只改冲突处，其余情节按事件卡保留；若确需改变该项状态，必须补写触发它的过渡事件。";
            AppAiWriteResult again = callWrite(job, retryPrompt);
            String next = cleanEpisode(again == null ? "" : again.getContent(), prevTail);
            if (next.length() >= MIN_BODY)
            {
                text = next;
                conflicts = WorkGenConsistencySupport.check(text, ledger, episode.getNo());
            }
        }
        if (!conflicts.isEmpty())
        {
            log.warn("第{}集重写后仍有硬事实冲突，已落库待人工复核：{}", episode.getNo(), conflicts);
        }

        // 按显式集号复用页面已保存的同序号空章（或重跑时覆盖原章），否则会多建一章
        SysWorkChapter chapter = workService.upsertGeneratedChapter(userId, workId, episode.getNo(),
                "第" + episode.getNo() + "集：" + episode.getTitle(), text, "", "0");
        episode.setChapterId(chapter.getChapterId());

        // 验收闭环：队列无人值守时，验收 fail 不能只留一条记录，要把意见回灌成一次重写。
        if (REVIEW_REWRITE > 0)
        {
            text = reviewAndRewrite(job, episode, chapter, text, prompt, prevTail, ledger);
        }

        // 摘要 + 台账合并：下一集的「前情」与「道具状态」靠它，失败不回滚章节，只记录警告。
        try
        {
            aiWriteService.summarizeChapter(workId, chapter.getChapterId(), text, null);
        }
        catch (Exception e)
        {
            if (isQuotaFailure(e))
            {
                throw e;
            }
            log.warn("第{}集摘要生成失败 workId={}：{}", episode.getNo(), workId, e.getMessage());
            episode.setError(clip("摘要/台账更新失败：" + e.getMessage(), 300));
        }

        // 章节资料（人物/物品/关系）：批量生成不能只落正文和摘要，否则每集的人物/物品/关系页永远为空。
        // 单集失败只影响本章资料，不回滚已生成正文；积分不足时保留正文，等待作者手动整理。
        try
        {
            chapterDraftService.generateMeta(new ChapterDraftService.Request(
                    workId, chapter.getChapterNo(), "只整理本章实际出场的人物、物品与关系，不要新增作品名单外的人物或道具。",
                    job.getModel(), null));
        }
        catch (Exception e)
        {
            if (isQuotaFailure(e))
            {
                throw e;
            }
            log.warn("第{}集章节资料生成失败 workId={}：{}", episode.getNo(), workId, e.getMessage());
            episode.setError(clip("本章人物/物品/关系整理失败：" + e.getMessage(), 300));
        }
    }

    /**
     * 末尾停在半句时补完：最多续写 2 轮；补不回来就退到最后一个完整句。
     *
     * 不补会让下一集从一句没说完的话接起，这是「对话被吞」的源头之一。
     */
    private String completeTail(WorkGenJob job, WorkGenEpisode episode, SysWorkLedger ledger, String text)
    {
        String body = text;
        for (int round = 0; round < 2 && WorkGenPromptSupport.endsMidway(body); round++)
        {
            String fixTail = WorkGenPromptSupport.buildContinuation(body, job, episode, ledger, promptService)
                    + "\n上一段停在半句，先从断处把这句台词或这个动作写完，再继续本集余下内容。";
            AppAiWriteResult more = callWrite(job, fixTail);
            String add = more == null || more.getContent() == null
                    ? ""
                    : WorkGenPromptSupport.stripRepeatedHead(more.getContent(), body);
            if (add.trim().isEmpty() && more != null && more.getContent() != null)
            {
                // 续写模型把上文重抄一遍时去重会清空，退回原始返回再试。
                add = more.getContent().trim();
            }
            if (add.trim().isEmpty())
            {
                break;
            }
            body = body + add;
            log.info("第{}集末尾半句已补齐 workId={} round={}", episode.getNo(), job.getWorkId(), round + 1);
        }
        if (WorkGenPromptSupport.endsMidway(body))
        {
            body = WorkGenPromptSupport.trimToLastSentence(body);
            log.warn("第{}集末尾半句未能补齐，已截到上一完整句 workId={}", episode.getNo(), job.getWorkId());
        }
        return body;
    }

    /**
     * 验收后按意见重写一集。
     *
     * 只处理承接类问题（因果/连续）：这两项是「上一集到本集跳场景、跳事件」的直接判据；
     * 写法、伏笔等其余 fail 项不触发重写，避免无人值守时无谓烧 token。
     * 重写只覆盖本集正文，事件卡节点、结尾钩子与台账状态不动。
     */
    private String reviewAndRewrite(WorkGenJob job, WorkGenEpisode episode, SysWorkChapter chapter,
            String text, String basePrompt, String prevTail, SysWorkLedger ledger) throws Exception
    {
        String current = text;
        boolean rewritten = false;
        Map<String, Object> lastReview = null;
        for (int round = 0; round < REVIEW_REWRITE; round++)
        {
            Map<String, Object> review;
            try
            {
                // 验收会写 sys_chapter_review / sys_ai_request 并扣积分，走和手动验收同一条链路。
                review = aiWriteService.reviewChapter(job.getWorkId(), chapter.getChapterId(), current, job.getModel());
            }
            catch (Exception e)
            {
                if (isQuotaFailure(e))
                {
                    throw e;
                }
                log.warn("第{}集验收调用失败，跳过回灌重写 workId={}：{}", episode.getNo(), job.getWorkId(), e.getMessage());
                return current;
            }
            lastReview = review;
            if (review == null)
            {
                log.warn("第{}集验收返回空结果，跳过回灌 workId={}", episode.getNo(), job.getWorkId());
                return current;
            }
            String issues = String.valueOf(review.getOrDefault("issues", ""));
            boolean pass = Boolean.TRUE.equals(review.get("pass"));
            // 承接断点不看总分：只要上一集停在对话/动作中途而本集开头没接，即使总分过也算硬问题。
            boolean hard = needsRewrite(issues)
                    || WorkGenPromptSupport.dropsUnfinishedDialogue(prevTail, current);
            if (!hard)
            {
                mergeStateBoard(job.getWorkId(), review, episode.getNo());
                if (!pass)
                {
                    log.info("第{}集验收未过但非承接类问题，留待人工处理：{}", episode.getNo(), clip(issues, 200));
                }
                return current;
            }
            log.warn("第{}集承接断点（pass={}），按意见重写 workId={}：{}", episode.getNo(), pass,
                    job.getWorkId(), clip(issues, 300));
            String lastLine = WorkGenPromptSupport.lastMeaningfulLine(prevTail);
            String retryPrompt = basePrompt
                    + "\n\n【验收退回意见（本集开场承接不合格，整集重写时逐条改掉）】\n- "
                    + issues.replace("\n", "\n- ")
                    + "\n重写要求：上一集最后一句是「" + lastLine + "」。"
                    + "本集开头第一段必须先给出对这句话的回应：由被问的一方开口，正面回答或明确拒绝、反问、被迫打断，"
                    + "这条回应必须落在正文前 100 字内，不许让上一集开口的人没得到任何答复就走掉或直接换场；"
                    + "回应之后才允许推进事件卡的后续节点。"
                    + "确实换场时，用一句话写明是「上集已收束／本集开启新的过渡事件／切到另一视角」，"
                    + "不许人物不提任何时间与起因就出现在新场景做新的事；"
                    + "承接信息全部写进人物动作与对白，不许出现「上一刻」「上集结尾」「这一段紧接上集」这类旁白式说明；"
                    + "事件卡的五个节点、结尾钩子、人物与道具状态一律照原设定保留，只修衔接与因果。";
            AppAiWriteResult again = callWrite(job, retryPrompt);
            String next = completeTail(job, episode, ledger,
                    cleanEpisode(again == null ? "" : again.getContent(), prevTail));
            if (next.length() < MIN_BODY)
            {
                log.warn("第{}集按验收意见重写未得到可用正文，保留原稿", episode.getNo());
                mergeStateBoard(job.getWorkId(), review, episode.getNo());
                return current;
            }
            workService.updateChapter(job.getUserId(), job.getWorkId(), chapter.getChapterId(),
                    "第" + episode.getNo() + "集：" + episode.getTitle(), next, "", "0");
            current = next;
            rewritten = true;
        }
        // 重写后的正文才是落库版本：必须再验一次，否则状态板收的是被推翻那版的状态。
        if (rewritten)
        {
            Map<String, Object> finalReview = null;
            try
            {
                finalReview = aiWriteService.reviewChapter(job.getWorkId(), chapter.getChapterId(), current, job.getModel());
            }
            catch (Exception e)
            {
                if (isQuotaFailure(e))
                {
                    throw e;
                }
                log.warn("第{}集重写后复检失败 workId={}：{}", episode.getNo(), job.getWorkId(), e.getMessage());
            }
            if (finalReview != null)
            {
                mergeStateBoard(job.getWorkId(), finalReview, episode.getNo());
                log.info("第{}集重写后复检 pass={} score={}", episode.getNo(),
                        finalReview.get("pass"), finalReview.get("score"));
            }
            else
            {
                mergeStateBoard(job.getWorkId(), lastReview, episode.getNo());
            }
        }
        return current;
    }

    /**
     * 把验收返回的状态增量并入状态板：同一条目以新值为准，保留集号与因由。
     *
     * 写回失败只记日志，不阻断本章落库——状态板是下一集的输入，缺一集不至于断更。
     */
    private void mergeStateBoard(Long workId, Map<String, Object> review, int chapterNo)
    {
        if (workId == null || review == null)
        {
            return;
        }
        Object deltaObj = review.get("stateDelta");
        String delta = deltaObj == null ? "" : String.valueOf(deltaObj);
        if (delta.isBlank())
        {
            return;
        }
        try
        {
            SysWorkLedger ledger = ledgerService.getLedger(workId);
            if (ledger == null)
            {
                ledger = new SysWorkLedger();
                ledger.setWorkId(workId);
            }
            ledger.setStateBoard(WorkStateBoardSupport.merge(ledger.getStateBoard(), delta, chapterNo));
            ledgerService.saveLedger(workId, ledger);
            log.info("第{}集状态板已更新 workId={}：{}", chapterNo, workId, clip(delta, 200));
        }
        catch (Exception e)
        {
            log.warn("第{}集状态板更新失败 workId={}：{}", chapterNo, workId, e.getMessage());
        }
    }

    /** 验收意见是否属于「本集与上一集接不上」：只有这两类才值得花钱重写。 */
    private boolean needsRewrite(String issues)
    {
        if (issues == null || issues.isBlank())
        {
            return false;
        }
        return issues.contains("因果") || issues.contains("连续") || issues.contains("causality") || issues.contains("continuity");
    }

    /** 正文清洗：去上一集首尾重复 → 超长按句收束；首版与重写版共用同一口径。 */
    private String cleanEpisode(String raw, String prevTail)
    {
        String cleaned = WorkGenPromptSupport.stripInvisible(
                WorkGenPromptSupport.stripRepeatedTail(
                        WorkGenPromptSupport.stripRepeatedHead(raw == null ? "" : raw, prevTail), prevTail));
        return WorkGenPromptSupport.clampEpisodeText(
                WorkGenPromptSupport.dropDanglingSpeaker(
                        WorkGenPromptSupport.toFullWidthPunct(cleaned)));
    }

    private AppAiWriteResult callWrite(WorkGenJob job, String prompt)
    {
        AppAiWriteRequest request = new AppAiWriteRequest();
        request.setPrompt(prompt);
        request.setWorkId(job.getWorkId());
        request.setType("script");
        request.setModel(job.getModel());
        return aiWriteService.write(request);
    }

    /**
     * 台账基线起草：用户只给题材与要求，不填台账，这里用同一输入与同一模型起草三件套。
     *
     * 只在对应字段为空时写入，已有台账（含人工填写）一律保留；
     * 三项都已存在时直接跳过，不产生额外 AI 调用与扣费。
     */
    private void bootstrap(WorkGenJob job)
    {
        SysWorkLedger ledger = ledgerService.getLedger(job.getWorkId());
        if (ledger == null)
        {
            ledger = new SysWorkLedger();
        }
        boolean needProps = isBlank(ledger.getProps());
        boolean needStyle = isBlank(ledger.getStyleGuide());
        boolean needCharacters = isBlank(ledger.getCharacters()) && isBlank(job.getCharacters());
        if (!needProps && !needStyle && !needCharacters)
        {
            return;
        }
        String prompt = WorkGenPromptSupport.buildBootstrapPrompt(job, promptService);
        Exception last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++)
        {
            try
            {
                AppAiWriteResult result = callWrite(job, prompt);
                String raw = result == null ? "" : result.getContent();
                Map<String, String> patch = WorkGenPromptSupport.parseBootstrap(raw);
                boolean hasAny = !patch.get("props").isEmpty() || !patch.get("styleGuide").isEmpty()
                        || !patch.get("characters").isEmpty();
                if (!hasAny)
                {
                    throw new IllegalStateException("AI 未返回可用的台账基线");
                }
                if (needProps && !patch.get("props").isEmpty())
                {
                    ledger.setProps(patch.get("props"));
                }
                if (needStyle && !patch.get("styleGuide").isEmpty())
                {
                    ledger.setStyleGuide(ensureStyleRange(patch.get("styleGuide")));
                }
                if (needCharacters && !patch.get("characters").isEmpty())
                {
                    ledger.setCharacters(patch.get("characters"));
                    if (isBlank(job.getCharacters()))
                    {
                        job.setCharacters(patch.get("characters"));
                    }
                }
                if (isBlank(job.getRoster()) && !patch.get("roster").isEmpty())
                {
                    job.setRoster(patch.get("roster"));
                }
                ledgerService.saveLedger(job.getWorkId(), ledger);
                jobMapper.updateContext(job);
                log.info("台账基线起草完成 workId={}：props={} styleGuide={} characters={}",
                        job.getWorkId(), !patch.get("props").isEmpty(),
                        !patch.get("styleGuide").isEmpty(), !patch.get("characters").isEmpty());
                return;
            }
            catch (Exception e)
            {
                last = e;
                log.warn("台账基线起草失败（第{}次）workId={}：{}", attempt, job.getWorkId(), e.getMessage());
            }
        }
        throw new IllegalStateException("台账基线起草失败：" + (last == null ? "未知原因" : last.getMessage()));
    }

    private static boolean isBlank(String text)
    {
        return text == null || text.isBlank();
    }

    /** 写法基线的字数口径由系统统一：只给上限 1500 字、不设下限，模型写成长篇字数时补一句覆盖。 */
    private static String ensureStyleRange(String style)
    {
        String text = style == null ? "" : style.trim();
        if (text.isEmpty() || text.contains("1500"))
        {
            return text;
        }
        return text + " 每集正文不超过 1500 字，不设下限，本集事重要可略超。";
    }

    /**
     * 异步线程绑定 App 身份。
     *
     * AiWriteServiceImpl 通过 identityProvider 读 userId 做配额与归属判定；
     * 后台线程没有 HTTP 安全上下文，这里用线程绑定身份，执行结束必须清理。
     */
    private void bindIdentity(Long userId)
    {
        BackgroundIdentity.set(userId);
    }

    /** 规整前端提交的集列表：去空、补状态、按集号排序。 */
    private List<WorkGenEpisode> normalize(String json)
    {
        List<WorkGenEpisode> episodes = parseEpisodes(json);
        List<WorkGenEpisode> valid = new ArrayList<>();
        for (WorkGenEpisode episode : episodes)
        {
            if (episode == null || episode.getTitle() == null || episode.getTitle().isBlank())
            {
                continue;
            }
            if (episode.getNo() == null)
            {
                episode.setNo(valid.size() + 1);
            }
            episode.setStatus(WorkGenEpisode.STATUS_PENDING);
            episode.setAttempts(0);
            episode.setError(null);
            episode.setChapterId(null);
            valid.add(episode);
        }
        valid.sort((a, b) -> Integer.compare(a.getNo(), b.getNo()));
        return valid;
    }

    private int countDone(List<WorkGenEpisode> episodes)
    {
        int done = 0;
        for (WorkGenEpisode episode : episodes)
        {
            if (WorkGenEpisode.STATUS_SUCCEEDED.equals(episode.getStatus()))
            {
                done++;
            }
        }
        return done;
    }

    /** 积分不足可能被下游服务包装，沿 cause 链识别，避免误当成普通 AI 抖动继续重试。 */
    private static boolean isQuotaFailure(Throwable e)
    {
        Throwable cur = e;
        while (cur != null)
        {
            if (cur instanceof AiQuotaInsufficientException)
            {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static String clip(String text, int limit)
    {
        if (text == null)
        {
            return null;
        }
        return text.length() > limit ? text.substring(0, limit) : text;
    }

    /** 供 Controller 组装进度响应（不含大字段）。 */
    public static Map<String, Object> toProgress(WorkGenJob job, List<WorkGenEpisode> episodes)
    {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("jobId", job.getJobId());
        data.put("workId", job.getWorkId());
        if (job.getWorkTitle() != null)
        {
            data.put("workTitle", job.getWorkTitle());
        }
        data.put("status", job.getStatus());
        data.put("total", job.getTotal());
        data.put("doneCount", job.getDoneCount());
        data.put("currentNo", job.getCurrentNo());
        data.put("currentTitle", job.getCurrentTitle());
        data.put("lastError", job.getLastError());
        data.put("createTime", job.getCreateTime());
        data.put("updateTime", job.getUpdateTime());
        List<Map<String, Object>> list = new ArrayList<>();
        for (WorkGenEpisode episode : episodes)
        {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("no", episode.getNo());
            item.put("title", episode.getTitle());
            item.put("status", episode.getStatus());
            item.put("chapterId", episode.getChapterId());
            item.put("error", episode.getError());
            item.put("attempts", episode.getAttempts());
            list.add(item);
        }
        data.put("episodes", list);
        return data;
    }
}
