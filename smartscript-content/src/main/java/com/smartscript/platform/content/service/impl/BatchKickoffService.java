package com.smartscript.platform.content.service.impl;

import static com.smartscript.platform.content.service.impl.StructuredWritingJson.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import com.fasterxml.jackson.databind.JsonNode;
import com.smartscript.platform.content.domain.SysWorkLedger;
import com.smartscript.platform.content.domain.WorkGenEpisode;
import com.smartscript.platform.content.domain.WorkGenJob;
import com.smartscript.platform.content.mapper.AppAiWriteRecordMapper;
import com.smartscript.platform.content.mapper.AppAiWriteRecordMapper.BlueprintRecord;
import com.smartscript.platform.content.service.AiCallResult;
import com.smartscript.platform.content.service.IAppWorkLedgerService;
import com.smartscript.platform.content.service.IWorkGenJobService;
import com.smartscript.platform.content.service.WorkGenPromptSupport;

/**
 * AI 起稿后一键生成整季。
 *
 * 资料确认页确认作品后调用：
 *   1. 用已确认的五段设定作为固定上下文，分批生成 N 集事件卡（不重写设定，人物口径不会漂移）；
 *   2. 把事件卡解析成集列表，直接提交给后台生成队列（bootstrap → 逐集正文 → 验收 → 摘要台账）；
 *   3. 返回队列进度，创建页/创作台据此轮询。
 *
 * 单次最多 50 集：事件卡约 6 集一批，50 集即 9 次左右调用；正文队列另计（每集一条）。
 *
 * @author smartscript
 */
@Service
public class BatchKickoffService
{
    private static final Logger log = LoggerFactory.getLogger(BatchKickoffService.class);

    /** 一次起稿最多生成的集数（与大纲集数上限同口径）。 */
    public static final int MAX_EPISODES = 50;

    private static final String CAPABILITY_OUTLINE = "outline";

    private static final Pattern CARD_HEAD = Pattern.compile(
            "(?m)^[\\t ]*第\\s*(\\d{1,3})\\s*集\\s*[：:][\\t ]*([^\\n]*)$");

    private final AiWriteServiceImpl ai;

    private final AppAiWriteRecordMapper records;

    private final IWorkGenJobService jobs;

    private final IAppWorkLedgerService ledgers;

    public BatchKickoffService(AiWriteServiceImpl ai, AppAiWriteRecordMapper records,
            IWorkGenJobService jobs, IAppWorkLedgerService ledgers)
    {
        this.ai = ai;
        this.records = records;
        this.jobs = jobs;
        this.ledgers = ledgers;
    }

    /**
     * 起稿确认后一键生成 N 集。
     *
     * @param userId    当前用户
     * @param workId    已确认并创建好的作品
     * @param count     目标集数（1–50）
     * @param model     模型（空则用起稿时选择的模型）
     * @param genre     题材（空则用起稿时的题材）
     * @param userPrompt 用户要求（空则用起稿时的要求）
     */
    public Map<String, Object> kickoff(Long userId, Long workId, int count, String model, String genre,
            String userPrompt)
    {
        if (userId == null || workId == null)
        {
            throw new IllegalArgumentException("缺少作品或用户信息");
        }
        int total = Math.min(Math.max(count, 1), MAX_EPISODES);
        BlueprintRecord row = records.selectBlueprintByWork(userId, workId);
        if (row == null)
        {
            throw new IllegalArgumentException("该作品还没有已确认的起稿资料，请先完成 AI 起稿");
        }
        JsonNode setup = parse(row.inputPrompt());
        JsonNode blueprint = parse(row.outputContent());
        SysWorkLedger ledger = ledgers.getLedger(workId);
        String setting = settingText(blueprint, ledger);
        String useModel = blank(model) ? text(setup.path("model")) : model.strip();
        String useGenre = blank(genre) ? text(setup.path("genre")) : genre.strip();
        String usePrompt = blank(userPrompt) ? text(setup.path("prompt")) : userPrompt.strip();
        String title = text(setup.path("title"));

        ai.checkPoints(userId);
        AiCallResult cards = ai.episodeCards(setting, useGenre, total, blank(useModel) ? null : useModel, delta -> { });
        String cardsText = cards.getContent() == null ? "" : cards.getContent();
        List<WorkGenEpisode> episodes = parseCards(cardsText, total);
        if (episodes.isEmpty())
        {
            throw new IllegalStateException("AI 没有返回可用的事件卡，请稍后重试");
        }

        // 事件卡按大纲口径落一条记录并扣积分（与单独生成大纲同一账本，便于在 AI 记录页追溯）。
        Long recordId = ai.saveRecord(userId, workId, CAPABILITY_OUTLINE,
                "[起稿]《" + title + "》" + total + "集事件卡",
                "【已确认作品资料】\n" + setting + "\n\n目标集数：" + total + " 集",
                cardsText, ai.resolveModel(cards), cards.getTotalTokens(), "success");
        ai.consumeStructuredPoints(userId, CAPABILITY_OUTLINE, recordId, cards.getTotalTokens());

        WorkGenJob job = new WorkGenJob();
        job.setOutline(WorkGenPromptSupport.normalizeOutlineScript(cardsText));
        job.setCharacters(ledger == null ? "" : ledger.getCharacters());
        job.setRoster(roster(blueprint, ledger));
        job.setGenre(useGenre);
        job.setUserPrompt(usePrompt);
        job.setModel(blank(useModel) ? null : useModel);
        job.setEpisodes(jobs.writeEpisodes(episodes));
        WorkGenJob created = jobs.create(userId, workId, job);
        log.info("起稿一键生成已入队 workId={} count={} jobId={} tokens={}", workId, total,
                created.getJobId(), cards.getTotalTokens());
        return WorkGenJobServiceImpl.toProgress(created, jobs.parseEpisodes(created.getEpisodes()));
    }

    /** 作品资料 → 五段设定文本；与大纲五段设定的段名、顺序保持一致。 */
    private static String settingText(JsonNode blueprint, SysWorkLedger ledger)
    {
        JsonNode story = blueprint.path("storyCore");
        StringBuilder sb = new StringBuilder();
        sb.append("『故事简介』");
        List<String> lines = new ArrayList<>();
        addLine(lines, text(story.path("logline")));
        addLine(lines, text(story.path("summary")));
        addLine(lines, text(story.path("coreConflict")));
        addLine(lines, text(story.path("endingTone")));
        sb.append(lines.isEmpty() ? "（未填写）" : String.join(" ", lines)).append("\n\n");

        sb.append("『主要人物』\n").append(value(ledger == null ? "" : ledger.getCharacters())).append("\n\n");
        sb.append("『人物关系』\n").append(value(ledger == null ? "" : ledger.getRelations())).append("\n\n");
        sb.append("『重要道具档案』\n").append(value(ledger == null ? "" : ledger.getProps())).append("\n\n");
        String style = value(ledger == null ? "" : ledger.getStyleGuide());
        sb.append("『写法基线』\n").append(style);
        if (!style.contains("1500"))
        {
            sb.append(style.isEmpty() ? "" : "\n").append("每集正文不超过 1500 字，不设下限，本集事重要可略超。");
        }
        return sb.toString();
    }

    private static String value(String text)
    {
        return blank(text) ? "（未填写）" : text.strip();
    }

    private static void addLine(List<String> lines, String text)
    {
        if (!blank(text))
        {
            lines.add(text.strip());
        }
    }

    /** 台账取不到人物时用 blueprint 的人物名单兜底。 */
    private static String roster(JsonNode blueprint, SysWorkLedger ledger)
    {
        StringBuilder names = new StringBuilder();
        for (JsonNode character : blueprint.path("characters"))
        {
            String name = text(character.path("name"));
            if (blank(name))
            {
                continue;
            }
            if (names.length() > 0)
            {
                names.append('、');
            }
            names.append(name);
        }
        return names.length() > 0 ? names.toString() : (ledger == null ? "" : ledger.getCharacters());
    }

    /**
     * 事件卡文本 → 集列表。
     *
     * 事件卡格式固定为「第N集：事件名」开头，后面跟开场承接/本集事件/冲突与推进/结果或反转/结尾钩子/本集出场；
     * 这里按行首集号切块，整块作为 card 交给后续正文写作，标题单独取。
     */
    static List<WorkGenEpisode> parseCards(String text, int total)
    {
        List<WorkGenEpisode> episodes = new ArrayList<>();
        if (text == null || text.isBlank())
        {
            return episodes;
        }
        Matcher m = CARD_HEAD.matcher(text);
        List<Integer> starts = new ArrayList<>();
        List<Integer> bodies = new ArrayList<>();
        List<Integer> numbers = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        while (m.find())
        {
            starts.add(m.start());
            bodies.add(m.end());
            numbers.add(Integer.parseInt(m.group(1)));
            titles.add(m.group(2).trim());
        }
        for (int i = 0; i < starts.size(); i++)
        {
            int from = bodies.get(i);
            int to = i + 1 < starts.size() ? starts.get(i + 1) : text.length();
            String body = text.substring(Math.min(from, text.length()), to).trim();
            WorkGenEpisode episode = new WorkGenEpisode();
            episode.setNo(numbers.get(i));
            String title = titles.get(i);
            episode.setTitle(blank(title) ? "第" + numbers.get(i) + "集" : title);
            episode.setCard(body);
            episodes.add(episode);
        }
        Map<Integer, WorkGenEpisode> byNo = new LinkedHashMap<>();
        for (WorkGenEpisode episode : episodes)
        {
            byNo.putIfAbsent(episode.getNo(), episode);
        }
        List<WorkGenEpisode> ordered = new ArrayList<>();
        for (int no = 1; no <= total; no++)
        {
            WorkGenEpisode episode = byNo.get(no);
            if (episode == null || blank(episode.getCard()))
            {
                throw new IllegalStateException("AI 事件卡缺少第 " + no + " 集，请重试（可先减少集数）");
            }
            episode.setTitle(clip(episode.getTitle(), 40));
            ordered.add(episode);
        }
        return ordered;
    }

    private static String clip(String text, int max)
    {
        return text != null && text.length() > max ? text.substring(0, max) : text;
    }

    private static boolean blank(String text)
    {
        return text == null || text.isBlank();
    }
}
