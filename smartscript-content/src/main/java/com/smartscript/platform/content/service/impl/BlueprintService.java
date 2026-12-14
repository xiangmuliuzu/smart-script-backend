package com.smartscript.platform.content.service.impl;

import static com.smartscript.platform.content.service.impl.StructuredWritingJson.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.NoSuchElementException;
import java.util.ConcurrentModificationException;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.domain.SysWorkLedger;
import com.smartscript.platform.content.dto.AppAiWriteRecordInsert;
import com.smartscript.platform.content.dto.AppWorkCreateRequest;
import com.smartscript.platform.content.exception.AiServiceUnavailableException;
import com.smartscript.platform.content.exception.AiQuotaInsufficientException;
import com.smartscript.platform.content.mapper.AppAiWriteRecordMapper;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.content.mapper.AppAiWriteRecordMapper.BlueprintRecord;
import com.smartscript.platform.content.service.AiCallResult;
import com.smartscript.platform.content.service.IAppWorkLedgerService;
import com.smartscript.platform.content.service.IAppWorkManageService;
import com.smartscript.platform.identity.IdentityProvider;

@Service
public class BlueprintService
{
    private static final Logger log = LoggerFactory.getLogger(BlueprintService.class);
    static final String TYPE = "blueprint";
    private static final String DRAFT = "draft";
    private static final String CONFIRMED = "confirmed";
    private static final String GENERATING = "generating";
    private static final String FAILED = "failed";
    private static final List<String> SETTING = List.of("storyCore", "world", "outline");
    private static final List<String> ROSTER = List.of("characters", "items", "relations");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AiWriteServiceImpl ai;
    private final AppAiWriteRecordMapper records;
    private final IAppWorkManageService works;
    private final IAppWorkLedgerService ledgers;
    private final IdentityProvider identity;
    private final TransactionTemplate transaction;
    private final Set<Long> generatingSessions = ConcurrentHashMap.newKeySet();

    @Autowired
    @Qualifier("threadPoolTaskExecutor")
    private TaskExecutor executor;

    /** 提示词配置服务（可缺省：缺省时回落内置默认） */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.smartscript.platform.content.service.AiPromptService promptService;

    /** 按作品存图时的归属校验（缺省时该路径不可用，与可选注入口径一致） */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SysContentWorkMapper workMapper;

    public BlueprintService(AiWriteServiceImpl ai, AppAiWriteRecordMapper records, IAppWorkManageService works,
            IAppWorkLedgerService ledgers, IdentityProvider identity, PlatformTransactionManager manager)
    {
        this.ai = ai;
        this.records = records;
        this.works = works;
        this.ledgers = ledgers;
        this.identity = identity;
        this.transaction = new TransactionTemplate(manager);
    }

    public record Request(String title, String inspiration, String genre, Integer episodes, BigDecimal minutes,
            String prompt, Long skillId, String model, Long sessionId) { }

    public record RegenerateRequest(Long sessionId, String section, String key, String instruction,
            String model, Long skillId) { }

    public ObjectNode generate(Request request, Consumer<String> stage, Consumer<String> delta)
    {
        ObjectNode setup = setup(request);
        Long userId = identity.currentUserId();
        checkContent(userId, setup);
        if (request.sessionId() != null)
        {
            return generateForSession(userId, request.sessionId(), existing -> {
                if (CONFIRMED.equals(existing.status()))
                {
                    throw new IllegalArgumentException("该会话已确认，请使用资料重生成接口");
                }
                ai.checkPoints(userId);
                Generated generated = generateBoth(setup.toString(), parse(existing.outputContent()),
                        request.model(), request.skillId(), stage, delta);
                setPlan(generated.blueprint(), setup);
                return saveGenerated(userId, existing, setup, generated);
            });
        }
        ai.checkPoints(userId);
        Generated generated = generateBoth(setup.toString(), object(), request.model(), request.skillId(), stage, delta);
        setPlan(generated.blueprint(), setup);
        return transaction.execute(status -> persist(userId, null, setup, generated));
    }

    public Long startJob(Request request)
    {
        ObjectNode setup = setup(request);
        Long userId = identity.currentUserId();
        Long retryId = request.sessionId();
        checkContent(userId, setup);
        ai.checkPoints(userId);
        String attempt = "blueprint-generation:" + UUID.randomUUID();
        String title = recordTitle(setup);
        Long jobId;
        if (retryId == null)
        {
            jobId = ai.saveRecord(userId, null, TYPE, title, setup.toString(), "{}", "", 0, GENERATING, attempt);
        }
        else
        {
            if (records.retryBlueprintJob(userId, retryId, attempt, title, setup.toString()) != 1)
            {
                throw new IllegalArgumentException("该起稿任务无法重试，请返回作品架查看当前状态");
            }
            jobId = retryId;
        }
        if (jobId == null)
        {
            throw new IllegalStateException("缺少起稿任务编号");
        }
        try
        {
            executor.execute(() -> runJob(userId, jobId, attempt, setup, request));
        }
        catch (RejectedExecutionException e)
        {
            failJob(userId, jobId, attempt, "AI 正忙，请稍后重试");
        }
        return jobId;
    }

    private void checkContent(Long userId, ObjectNode setup)
    {
        ai.checkContent(userId, text(setup.path("title")) + "\n" + text(setup.path("inspiration"))
                + "\n" + text(setup.path("genre")) + "\n" + text(setup.path("prompt")));
    }

    private void runJob(Long userId, Long jobId, String attempt, ObjectNode setup, Request request)
    {
        try
        {
            Generated generated = generateBoth(setup.toString(), object(), request.model(), request.skillId(), stage -> {
                String progress = object().put("stage", stage).toString();
                if (records.updateBlueprintJob(userId, jobId, attempt, GENERATING, progress, null, 0) != 1)
                {
                    throw new ConcurrentModificationException();
                }
            }, ignored -> { });
            setPlan(generated.blueprint(), setup);
            String output = generated.blueprint().put("status", DRAFT).put("updatedAt", now()).toString();
            transaction.executeWithoutResult(status -> {
                if (records.updateBlueprintJob(userId, jobId, attempt, DRAFT, output,
                        generated.model(), generated.tokens()) == 1)
                {
                    ai.consumeStructuredPoints(userId, TYPE, jobId, generated.tokens());
                }
            });
        }
        catch (ConcurrentModificationException ignored)
        {
            // 已过期或已开始新尝试，旧任务的结果不再写入。
        }
        catch (RuntimeException e)
        {
            log.warn("Blueprint generation job {} failed ({})", jobId, e.getClass().getSimpleName());
            failJob(userId, jobId, attempt, e instanceof AiQuotaInsufficientException
                    ? e.getMessage() : "作品资料生成失败，请重试");
        }
    }

    private void failJob(Long userId, Long jobId, String attempt, String message)
    {
        records.updateBlueprintJob(userId, jobId, attempt, FAILED, object().put("error", message).toString(), null, 0);
    }

    public List<Map<String, Object>> listJobs()
    {
        return records.selectBlueprintJobs(identity.currentUserId()).stream().map(row -> job(row, false)).toList();
    }

    public Map<String, Object> getJob(Long jobId)
    {
        BlueprintRecord row = records.selectBlueprintJob(identity.currentUserId(), jobId);
        if (row == null)
        {
            throw new java.util.NoSuchElementException("起稿任务不存在");
        }
        return job(row, true);
    }

    private static Map<String, Object> job(BlueprintRecord row, boolean includeSetup)
    {
        ObjectNode setup = parse(row.inputPrompt());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sessionId", row.recordId().toString());
        result.put("status", row.status());
        result.put("title", text(setup.path("title")));
        result.put("genre", text(setup.path("genre")));
        result.put("updatedAt", row.updatedAt());
        if (includeSetup)
        {
            result.put("setup", asMap(setup));
            if (DRAFT.equals(row.status()))
            {
                result.put("blueprint", asMap(parse(row.outputContent())));
            }
        }
        if (row.workId() != null)
        {
            result.put("workId", row.workId().toString());
        }
        if (GENERATING.equals(row.status()))
        {
            result.put("stage", text(parse(row.outputContent()).path("stage")));
        }
        if (FAILED.equals(row.status()))
        {
            String error = text(parse(row.outputContent()).path("error"));
            result.put("error", error.isEmpty() ? "生成已中断，请重试" : error);
        }
        return result;
    }

    public Map<String, Object> get(Long sessionId)
    {
        return response(session(identity.currentUserId(), sessionId, false));
    }

    public Map<String, Object> getForWork(Long workId)
    {
        BlueprintRecord row = records.selectBlueprintByWork(identity.currentUserId(), workId);
        return row == null ? null : response(row);
    }

    private static Map<String, Object> response(BlueprintRecord row)
    {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sessionId", row.recordId());
        data.put("status", row.status());
        data.put("title", text(parse(row.inputPrompt()).path("title")));
        data.put("updatedAt", row.updatedAt());
        data.put("blueprint", asMap(parse(row.outputContent())));
        if (row.workId() != null)
        {
            data.put("workId", row.workId());
        }
        return data;
    }

    public ObjectNode regenerate(RegenerateRequest request, Consumer<String> stage, Consumer<String> delta)
    {
        if (request == null || request.section() == null || (!"all".equals(request.section())
                && !SETTING.contains(request.section()) && !ROSTER.contains(request.section())))
        {
            throw new IllegalArgumentException("资料类型无效");
        }
        String section = request.section();
        String key = optional(request.key());
        if (key != null && !List.of("characters", "items").contains(section))
        {
            throw new IllegalArgumentException("只有人物和物品支持按 key 重生成");
        }
        String instruction = optional(request.instruction());
        validateLength(instruction, 10000, "重生成说明");
        Long userId = identity.currentUserId();
        ai.checkContent(userId, instruction);
        return generateForSession(userId, request.sessionId(), row -> {
            ObjectNode setup = parse(row.inputPrompt());
            ObjectNode current = parse(row.outputContent());
            ObjectNode context = object().set("setup", setup);
            context.set("current", current);
            context.put("instruction", instruction);
            if (key != null)
            {
                context.set("target", findEntry(current.path(section), key));
            }
            String model = request.model() == null ? optional(text(setup.path("model"))) : request.model();
            Long skillId = request.skillId();
            if (skillId == null && setup.path("skillId").isIntegralNumber())
            {
                skillId = setup.path("skillId").longValue();
            }
            ai.checkPoints(userId);
            Generated generated;
            if ("all".equals(section))
            {
                generated = generateBoth(context.toString(), current, model, skillId, stage, delta);
                setPlan(generated.blueprint(), setup);
            }
            else
            {
                stage.accept(stageName(section));
                AiCallResult result = ai.structuredStream(prompt(List.of(section)) + (key == null ? ""
                        : "\n只重写 target 对应的条目，返回一个单元素数组，保留其 key。"),
                        context.toString(), model, skillId, delta);
                JsonNode value = modelObject(result).path(section);
                BlueprintStructure.merge(current, section, key, value);
                generated = new Generated(current, result.getTotalTokens(), ai.resolveModel(result), result.isTruncated());
                if ("characters".equals(section))
                {
                    // 人物重写后 key / 名称可能变化，关系图必须基于最新人物重算，
                    // 否则 App 端关系边会指向不存在的人物。
                    stage.accept(stageName("relations"));
                    ObjectNode relationContext = object().set("setup", setup);
                    relationContext.set("current", current);
                    relationContext.put("instruction", instruction);
                    AiCallResult relationResult = ai.structuredStream(prompt(List.of("relations")),
                            relationContext.toString(), model, skillId, delta);
                    JsonNode relations = modelObject(relationResult).path("relations");
                    BlueprintStructure.merge(current, "relations", null, relations);
                    generated = new Generated(current,
                            generated.tokens() + relationResult.getTotalTokens(),
                            ai.resolveModel(relationResult),
                            generated.truncated() || relationResult.isTruncated());
                }
            }
            return saveGenerated(userId, row, setup, generated);
        });
    }

    private ObjectNode generateForSession(Long userId, Long sessionId, Function<BlueprintRecord, ObjectNode> generate)
    {
        BlueprintRecord row = session(userId, sessionId, false);
        if (!generatingSessions.add(sessionId))
        {
            throw new ConcurrentModificationException("该作品资料正在生成，请稍后再试");
        }
        try
        {
            return generate.apply(row);
        }
        finally
        {
            generatingSessions.remove(sessionId);
        }
    }

    private ObjectNode saveGenerated(Long userId, BlueprintRecord before, ObjectNode setup, Generated generated)
    {
        return transaction.execute(status -> {
            BlueprintRecord current = session(userId, before.recordId(), true);
            // 跨实例生成或确认改变了快照时，拒绝过期结果并且不扣费。
            if (!before.equals(current))
            {
                throw new ConcurrentModificationException("作品资料已更新，请刷新后重试");
            }
            if (CONFIRMED.equals(current.status())
                    && !ledgers.saveLedger(current.workId(), BlueprintStructure.ledger(generated.blueprint())))
            {
                throw new IllegalStateException("同步作品台账失败");
            }
            return persist(userId, current, setup, generated);
        });
    }

    public Long confirm(Long sessionId)
    {
        Long userId = identity.currentUserId();
        return transaction.execute(status -> {
            BlueprintRecord row = session(userId, sessionId, true);
            if (CONFIRMED.equals(row.status()))
            {
                return row.workId();
            }
            ObjectNode setup = parse(row.inputPrompt());
            ObjectNode blueprint = parse(row.outputContent());
            AppWorkCreateRequest request = new AppWorkCreateRequest();
            request.setTitle(text(setup.path("title")));
            request.setDescription(BlueprintStructure.summary(blueprint));
            int duration = setup.path("minutes").decimalValue().multiply(BigDecimal.valueOf(60)).intValueExact();
            request.setDuration(duration);
            Long workId = works.createWork(request);
            if (workId == null || !ledgers.saveLedger(workId, BlueprintStructure.ledger(blueprint)))
            {
                throw new IllegalStateException("创建 Blueprint 作品失败");
            }
            blueprint.put("status", CONFIRMED).put("updatedAt", now());
            if (records.confirmBlueprint(userId, sessionId, workId, blueprint.toString()) != 1)
            {
                throw new IllegalStateException("确认 Blueprint 会话失败");
            }
            return workId;
        });
    }

    public Map<String, Object> saveMedia(Long sessionId, Map<String, Object> mediaBody)
    {
        if (mediaBody == null || mediaBody.isEmpty())
        {
            throw new IllegalArgumentException("缺少图片资料");
        }
        JsonNode media = fromMap(mediaBody);
        Long userId = identity.currentUserId();
        return transaction.execute(status -> {
            BlueprintRecord row = session(userId, sessionId, true);
            ObjectNode blueprint = parse(row.outputContent());
            mergeMedia(blueprint, media);
            String updatedAt = now();
            blueprint.put("status", row.status()).put("updatedAt", updatedAt);
            String output = blueprint.toString();
            validateLength(output, 1_000_000, "作品资料");
            if (records.updateBlueprintOutput(userId, row.recordId(), output) != 1)
            {
                throw new IllegalStateException("保存作品图片失败");
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("sessionId", row.recordId());
            data.put("status", row.status());
            data.put("updatedAt", updatedAt);
            data.put("blueprint", asMap(blueprint));
            return data;
        });
    }

    /**
     * 按作品写回图片资料（手动建作品 / 无 AI 起稿会话时用）：
     * 已有确认会话则直接合并；没有时以当前台账为底还原一份结构化资料并新建
     * 已确认会话再合并——手动添加的人物/物品生成三视图不再依赖先跑一次 AI 起稿。
     * 还原口径与 APP 端 ledgerToBlueprint 对齐（主要人物/重要道具档案逐行解析）。
     */
    public Map<String, Object> saveMediaForWork(Long workId, Map<String, Object> mediaBody)
    {
        if (mediaBody == null || mediaBody.isEmpty())
        {
            throw new IllegalArgumentException("缺少图片资料");
        }
        JsonNode media = fromMap(mediaBody);
        Long userId = identity.currentUserId();
        return transaction.execute(status -> {
            SysWork work = ownedWorkForMedia(userId, workId);
            BlueprintRecord row = records.selectBlueprintByWork(userId, workId);
            ObjectNode blueprint;
            Long recordId;
            String updatedAt = now();
            if (row == null)
            {
                blueprint = blueprintFromLedger(ledgers.getLedger(workId));
                mergeMedia(blueprint, media);
                blueprint.put("status", CONFIRMED).put("updatedAt", updatedAt);
                String output = blueprint.toString();
                validateLength(output, 1_000_000, "作品资料");
                AppAiWriteRecordInsert insert = new AppAiWriteRecordInsert();
                insert.setUserId(userId);
                insert.setWorkId(workId);
                insert.setTitle(work.getTitle() == null ? "" : work.getTitle().strip());
                insert.setWriteType(TYPE);
                // pov/language_style/pace 三列 NOT NULL 且无默认值，非 AI 生成的资料写回同样按空串占位
                insert.setPov("");
                insert.setLanguageStyle("");
                insert.setPace("");
                insert.setInputPrompt("{}");
                insert.setOutputContent(output);
                insert.setWordCount(output.length());
                insert.setAiModel("");
                insert.setTokensUsed(0);
                insert.setStatus(CONFIRMED);
                insert.setRemark("{\"confirmedWorkId\":" + workId + "}");
                if (records.insertWriteRecord(insert) != 1 || insert.getRecordId() == null)
                {
                    throw new IllegalStateException("保存作品图片失败");
                }
                recordId = insert.getRecordId();
            }
            else
            {
                blueprint = parse(row.outputContent());
                for (String section : MEDIA_SECTIONS.keySet()) {
                    if (!blueprint.path(section).isArray()) {
                        blueprint.putArray(section);
                    }
                }
                mergeMedia(blueprint, media);
                blueprint.put("status", row.status()).put("updatedAt", updatedAt);
                String output = blueprint.toString();
                validateLength(output, 1_000_000, "作品资料");
                if (records.updateBlueprintOutput(userId, row.recordId(), output) != 1)
                {
                    throw new IllegalStateException("保存作品图片失败");
                }
                recordId = row.recordId();
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("sessionId", recordId);
            data.put("status", CONFIRMED);
            data.put("updatedAt", updatedAt);
            data.put("blueprint", asMap(blueprint));
            return data;
        });
    }

    private SysWork ownedWorkForMedia(Long userId, Long workId)
    {
        if (workMapper == null)
        {
            throw new IllegalArgumentException("作品不存在");
        }
        SysWork work = workId == null ? null : workMapper.selectWorkById(workId);
        if (work == null)
        {
            throw new NoSuchElementException("作品不存在");
        }
        if (userId == null || !Objects.equals(work.getAuthorId(), userId))
        {
            throw new SecurityException("无权操作该作品");
        }
        return work;
    }

    private static final Set<String> LEDGER_ROSTER_HEADERS = Set.of(
            "姓名", "身份", "性格", "动机", "目标", "状态", "背景", "当前状态",
            "主要人物", "人物", "角色", "人物关系", "人物便签", "人物增补", "新增人物",
            "故事简介", "人物卡", "本章出场", "本章人物", "重要道具档案", "写法基线",
            "世界观", "故事主线", "结尾悬念");

    /** 台账十类自由文本 → 结构化资料（与 APP ledgerToBlueprint 同口径的最小还原）。 */
    private static ObjectNode blueprintFromLedger(SysWorkLedger ledger)
    {
        ObjectNode blueprint = parse("{}");
        ObjectNode storyCore = blueprint.putObject("storyCore");
        String summary = ledger == null || ledger.getStorySummary() == null
                ? "" : ledger.getStorySummary().strip();
        storyCore.put("summary", summary);
        storyCore.put("logline", summary.split("。", 2)[0]);

        List<String> styleLines = cleanLines(ledger == null ? "" : ledger.getStyleGuide());
        storyCore.put("narrativeStyle", styleLines.isEmpty() ? "" : styleLines.get(0));
        storyCore.put("contentBoundary",
                styleLines.size() > 1 ? String.join(" ", styleLines.subList(1, styleLines.size())) : "");

        ObjectNode world = blueprint.putObject("world");
        ObjectNode outline = blueprint.putObject("outline");
        int planEpisodes = 12;
        double minutes = 2.0;
        ArrayNode rules = world.putArray("rules");
        if (ledger != null)
        {
            for (String line : cleanLines(ledger.getStateBoard()))
            {
                int split = firstColon(line);
                if (split <= 0) continue;
                String label = line.substring(0, split).strip();
                String detail = line.substring(split + 1).strip();
                switch (label)
                {
                    case "核心冲突" -> storyCore.put("coreConflict", detail);
                    case "结局基调" -> storyCore.put("endingTone", detail);
                    case "世界观" -> world.put("setting", detail);
                    default -> {
                        if (label.startsWith("计划集数")) {
                            try { planEpisodes = Integer.parseInt(detail.replaceAll("\\D", "")); } catch (RuntimeException ignored) { }
                        } else if (label.startsWith("单集时长")) {
                            try { minutes = Double.parseDouble(detail.replaceAll("[^0-9.]", "")); } catch (RuntimeException ignored) { }
                        } else if (!detail.isEmpty()) {
                            rules.addObject().put("name", label).put("detail", detail);
                        }
                    }
                }
            }
            List<String> constraints = cleanLines(
                    ledger.getThreads() == null || ledger.getThreads().isBlank()
                            ? ledger.getForeshadow() : ledger.getThreads());
            ArrayNode constraintArray = world.putArray("constraints");
            for (String constraint : constraints) constraintArray.add(constraint);

            String mainline = "";
            String ending = "";
            ArrayNode acts = outline.putArray("acts");
            for (String line : cleanLines(ledger.getOutline()))
            {
                if (line.startsWith("故事主线")) { mainline = afterLabel(line); }
                else if (line.startsWith("结尾悬念")) { ending = afterLabel(line); }
                else if (line.matches("^#?[\\s>]*第\\s*[一二三四五六七八九十]\\s*幕.*$")) {
                    acts.addObject().put("name", line.split("[：:（(]")[0].strip())
                            .put("range", "").put("summary", afterLabel(line));
                }
            }
            outline.put("mainline", mainline.isEmpty() ? summary.split("。", 2)[0] : mainline);
            outline.put("endingHanger", ending);
        }
        blueprint.put("planEpisodes", planEpisodes);
        blueprint.put("minutesPerEpisode", minutes);

        ArrayNode characters = blueprint.putArray("characters");
        Map<String, String> characterKeys = new LinkedHashMap<>();
        if (ledger != null)
        {
            for (String line : cleanLines(ledger.getCharacters()))
            {
                ObjectNode character = parseLedgerCharacter(line);
                if (character == null) continue;
                characters.add(character);
                characterKeys.put(text(character.path("name")), text(character.path("key")));
            }
        }
        ArrayNode items = blueprint.putArray("items");
        if (ledger != null)
        {
            boolean fromProps = false;
            for (String line : cleanLines(ledger.getProps()))
            {
                ObjectNode item = parseLedgerProp(line);
                if (item != null) { items.add(item); fromProps = true; }
            }
            if (!fromProps)
            {
                for (String line : cleanLines(ledger.getItems()))
                {
                    ObjectNode item = parseLedgerItem(line);
                    if (item != null) items.add(item);
                }
            }
        }
        ArrayNode relations = blueprint.putArray("relations");
        if (ledger != null)
        {
            Set<String> seenPairs = new HashSet<>();
            for (String line : cleanLines(ledger.getRelations()))
            {
                int arrow = line.indexOf("↔");
                if (arrow <= 0) continue;
                String rest = line.substring(arrow + 1);
                int split = firstColon(rest);
                if (split <= 0) continue;
                String a = characterKeys.get(line.substring(0, arrow).strip());
                String b = characterKeys.get(rest.substring(0, split).strip());
                if (a == null || b == null || a.equals(b)) continue;
                String pair = a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a;
                if (!seenPairs.add(pair)) continue;
                String label = rest.substring(split + 1).strip();
                boolean dash = label.contains("虚线") || label.contains("隐瞒") || label.contains("质疑");
                relations.addObject().put("a", a).put("b", b)
                        .put("label", label.replaceAll("[（(]虚线[）)]", "").strip())
                        .put("dash", dash);
            }
        }
        blueprint.put("status", CONFIRMED);
        blueprint.put("updatedAt", now());
        return blueprint;
    }

    private static List<String> cleanLines(String value)
    {
        List<String> lines = new ArrayList<>();
        if (value == null) return lines;
        for (String line : value.replace("\r\n", "\n").split("\n"))
        {
            String cleaned = line.strip();
            if (!cleaned.isEmpty()) lines.add(cleaned);
        }
        return lines;
    }

    private static int firstColon(String line)
    {
        int full = line.indexOf('：');
        int half = line.indexOf(':');
        if (full < 0) return half;
        if (half < 0) return full;
        return Math.min(full, half);
    }

    private static String afterLabel(String line)
    {
        int split = firstColon(line);
        return split <= 0 ? "" : line.substring(split + 1).strip();
    }

    /** `姓名（年龄/性别）：身份｜外貌｜性格｜目标｜成长线｜秘密`，与 APP parseLedgerCharacters 对齐。 */
    private static ObjectNode parseLedgerCharacter(String line)
    {
        int split = firstColon(line);
        if (split <= 0) return null;
        String head = line.substring(0, split).strip()
                .replaceFirst("^[\\s#>*·•\\-]*", "").strip();
        String name = head;
        String age = "";
        String gender = "";
        int open = Math.max(head.indexOf('（'), head.indexOf('('));
        if (open > 0)
        {
            name = head.substring(0, open).strip();
            int close = Math.max(head.indexOf('）'), head.indexOf(')'));
            String identity = close > open ? head.substring(open + 1, close) : "";
            String[] parts = identity.split("[/／、,，]");
            if (parts.length > 0) age = parts[0].strip();
            if (parts.length > 1) gender = parts[1].strip();
        }
        if (name.isEmpty() || name.length() > 24 || LEDGER_ROSTER_HEADERS.contains(name)) return null;
        String[] fields = line.substring(split + 1).split("[｜|]", -1);
        ObjectNode node = parse("{}");
        node.put("key", nameKey("c", name));
        node.put("name", name);
        node.put("age", age);
        node.put("gender", gender);
        node.put("role", fieldAt(fields, 0));
        node.put("appearance", fieldAt(fields, 1));
        node.put("trait", fieldAt(fields, 2));
        node.put("goal", fieldAt(fields, 3));
        node.put("growth", fieldAt(fields, 4));
        node.put("secret", fieldAt(fields, 5));
        return node;
    }

    /** `名称｜件数｜持有人｜状态｜外观`，与 APP parseLedgerProps 对齐。 */
    private static ObjectNode parseLedgerProp(String line)
    {
        String[] cells = line.split("[｜|]", -1);
        String name = cells.length == 0 ? "" : cells[0].strip();
        if (name.isEmpty() || LEDGER_ROSTER_HEADERS.contains(name)) return null;
        ObjectNode node = parse("{}");
        node.put("key", nameKey("i", name));
        node.put("name", name);
        node.put("count", fieldAt(cells, 1));
        node.put("owner", fieldAt(cells, 2));
        node.put("state", fieldAt(cells, 3));
        node.put("desc", fieldAt(cells, 4));
        return node;
    }

    /** `名称：状态`（重要道具档案缺失时的台账物品行）。 */
    private static ObjectNode parseLedgerItem(String line)
    {
        int split = firstColon(line);
        if (split <= 0) return null;
        String name = line.substring(0, split).strip();
        if (name.isEmpty() || LEDGER_ROSTER_HEADERS.contains(name)) return null;
        ObjectNode node = parse("{}");
        node.put("key", nameKey("i", name));
        node.put("name", name);
        node.put("state", line.substring(split + 1).strip());
        return node;
    }

    private static String fieldAt(String[] fields, int index)
    {
        return index < fields.length ? fields[index].strip() : "";
    }

    private static final Map<String, List<String>> MEDIA_SECTIONS = Map.of(
            "characters", List.of("threeViewUrls", "portraitUrl"),
            "items", List.of("imageUrl", "threeViewUrls"));

    private static void mergeMedia(ObjectNode blueprint, JsonNode media)
    {
        MEDIA_SECTIONS.forEach((section, fields) -> {
            JsonNode patches = media.path(section);
            if (!patches.isObject())
            {
                return;
            }
            JsonNode entriesNode = blueprint.path(section);
            if (!entriesNode.isArray())
            {
                throw new IllegalArgumentException("作品资料缺少 " + section + " 列表");
            }
            ArrayNode entries = (ArrayNode) entriesNode;
            patches.fields().forEachRemaining(patch -> mergeMediaEntry(entries, patch.getKey(), patch.getValue(), fields));
        });
    }

    private static void mergeMediaEntry(ArrayNode entries, String key, JsonNode patch, List<String> fields)
    {
        if (optional(key) == null || !patch.isObject())
        {
            throw new IllegalArgumentException("图片资料格式不正确");
        }
        ObjectNode entry = null;
        for (JsonNode node : entries)
        {
            if (node.isObject() && key.equals(text(node.path("key"))))
            {
                entry = (ObjectNode) node;
                break;
            }
        }
        if (entry == null)
        {
            // key 对不上时按名称兜底命中已有条目，避免生成一条只有图片的重复条目、
            // 列表里原条目仍显示默认图。
            String patchName = text(patch.path("name"));
            if (!patchName.isEmpty())
            {
                for (JsonNode node : entries)
                {
                    if (node.isObject() && patchName.equals(text(node.path("name"))))
                    {
                        entry = (ObjectNode) node;
                        break;
                    }
                }
            }
        }
        if (entry == null)
        {
            entry = entries.addObject();
            entry.put("key", key);
            copyMediaText(patch, entry, "name");
            copyMediaText(patch, entry, "role");
        }
        for (String field : fields)
        {
            JsonNode value = patch.path(field);
            if (value.isObject())
            {
                ObjectNode holder = entry.path(field).isObject()
                        ? (ObjectNode) entry.path(field) : entry.putObject(field);
                value.fields().forEachRemaining(item -> putMediaUrl(holder, item.getKey(), item.getValue()));
            }
            else if (!value.isMissingNode())
            {
                putMediaUrl(entry, field, value);
            }
        }
    }

    private static void copyMediaText(JsonNode from, ObjectNode to, String field)
    {
        JsonNode value = from.path(field);
        if (value.isTextual() && !value.textValue().isBlank())
        {
            to.put(field, limit(value.textValue().strip(), 100));
        }
    }

    private static void putMediaUrl(ObjectNode target, String field, JsonNode value)
    {
        if (optional(field) == null || !value.isTextual())
        {
            throw new IllegalArgumentException("图片地址必须是字符串");
        }
        String url = value.textValue().strip();
        if (url.isEmpty())
        {
            target.remove(field);
            return;
        }
        if (url.length() > 500 || !url.startsWith("/") && !url.startsWith("http://") && !url.startsWith("https://"))
        {
            throw new IllegalArgumentException("图片地址不合法");
        }
        target.put(field, url);
    }

    private Generated generateBoth(String input, ObjectNode previous, String model, Long skillId, Consumer<String> stage,
            Consumer<String> delta)
    {
        stage.accept("story");
        AiCallResult first = ai.structuredStream(prompt(SETTING), input, model, skillId, delta);
        ObjectNode result = BlueprintStructure.normalize(modelObject(first), SETTING);
        stage.accept("world");
        stage.accept("characters");
        AiCallResult second = ai.structuredStream(prompt(ROSTER), input + "\n已生成的故事、世界和大纲：\n" + result,
                model, skillId, delta);
        BlueprintStructure.mergeRoster(result, modelObject(second), previous);
        stage.accept("items");
        stage.accept("outline");
        return new Generated(result, Math.addExact(first.getTotalTokens(), second.getTotalTokens()),
                ai.resolveModel(second), first.isTruncated() || second.isTruncated());
    }

    static ObjectNode modelObject(AiCallResult result)
    {
        try
        {
            return parse(result.getContent());
        }
        catch (AiServiceUnavailableException e)
        {
            if (result.isTruncated())
            {
                throw new AiServiceUnavailableException("AI 输出被截断，请精简要求后重试");
            }
            throw e;
        }
    }

    private ObjectNode persist(Long userId, BlueprintRecord row, ObjectNode setup, Generated generated)
    {
        String status = row == null ? DRAFT : row.status();
        ObjectNode blueprint = generated.blueprint().put("status", status).put("updatedAt", now());
        String title = recordTitle(setup);
        Long id;
        if (row == null)
        {
            id = ai.saveRecord(userId, null, TYPE, title, setup.toString(), blueprint.toString(),
                    generated.model(), generated.tokens(), status);
        }
        else
        {
            id = row.recordId();
            if (records.updateBlueprint(userId, id, title, setup.toString(), blueprint.toString(),
                    generated.model(), generated.tokens()) != 1)
            {
                throw new IllegalStateException("保存 Blueprint 会话失败");
            }
        }
        if (id == null)
        {
            throw new IllegalStateException("缺少 Blueprint 会话编号");
        }
        int points = ai.consumeStructuredPoints(userId, TYPE, id, generated.tokens());
        return object().put("done", true).put("sessionId", id).put("quotaUsed", points)
                .put("truncated", generated.truncated()).set("blueprint", blueprint);
    }

    private BlueprintRecord session(Long userId, Long id, boolean lock)
    {
        BlueprintRecord row = id == null || id <= 0 ? null : records.selectBlueprint(userId, id, lock);
        if (row == null)
        {
            throw new java.util.NoSuchElementException("Blueprint 会话不存在");
        }
        return row;
    }

    private static ObjectNode setup(Request request)
    {
        if (request == null || optional(request.title()) == null)
        {
            throw new IllegalArgumentException("请填写作品标题");
        }
        String title = request.title().strip();
        validateLength(title, 100, "作品标题");
        validateLength(request.inspiration(), 10000, "作品灵感");
        validateLength(request.genre(), 100, "题材");
        validateLength(request.prompt(), 10000, "起稿要求");
        int episodes = request.episodes() == null ? 12 : request.episodes();
        BigDecimal minutes = request.minutes() == null ? BigDecimal.valueOf(2) : request.minutes();
        if (episodes < 1 || episodes > 60 || minutes.signum() <= 0 || minutes.compareTo(BigDecimal.valueOf(60)) > 0
                || minutes.multiply(BigDecimal.valueOf(60)).stripTrailingZeros().scale() > 0)
        {
            throw new IllegalArgumentException("请填写 1–60 集及可换算为整秒的单集时长（最多 60 分钟）");
        }
        ObjectNode setup = object().put("title", title).put("inspiration", optional(request.inspiration()))
                .put("genre", optional(request.genre())).put("episodes", episodes).put("minutes", minutes)
                .put("prompt", optional(request.prompt())).put("model", optional(request.model()));
        if (request.skillId() != null)
        {
            setup.put("skillId", request.skillId());
        }
        return setup;
    }

    private static void setPlan(ObjectNode blueprint, ObjectNode setup)
    {
        blueprint.set("planEpisodes", setup.path("episodes"));
        blueprint.set("minutesPerEpisode", setup.path("minutes"));
    }

    private static String recordTitle(ObjectNode setup)
    {
        return "[起稿]《" + limit(text(setup.path("title")), 94) + "》";
    }

    static JsonNode findEntry(JsonNode entries, String key)
    {
        for (JsonNode entry : entries)
        {
            if (key.equals(text(entry.path("key"))))
            {
                return entry;
            }
        }
        throw new IllegalArgumentException("指定的人物或物品不存在");
    }

    static String optional(String text)
    {
        return text == null || text.isBlank() ? null : text.strip();
    }

    static void validateLength(String text, int max, String field)
    {
        if (text != null && text.codePointCount(0, text.length()) > max)
        {
            throw new IllegalArgumentException(field + "过长");
        }
    }

    private static String now()
    {
        return LocalDateTime.now().format(DATE);
    }

    private static String stageName(String section)
    {
        return "storyCore".equals(section) ? "story" : section;
    }

    private String prompt(List<String> sections)
    {
        List<String> lines = sections.stream().map(this::schema).toList();
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("sections", String.join("\n", lines));
        return promptText(com.smartscript.platform.content.service.AiPrompts.BLUEPRINT, vars);
    }

    /** 各段输出 schema：库内可编辑，缺配置时回落内置默认。 */
    private String schema(String section)
    {
        String key = switch (section)
        {
            case "storyCore" -> com.smartscript.platform.content.service.AiPrompts.BLUEPRINT_STORY_CORE;
            case "world" -> com.smartscript.platform.content.service.AiPrompts.BLUEPRINT_WORLD;
            case "outline" -> com.smartscript.platform.content.service.AiPrompts.BLUEPRINT_OUTLINE;
            case "characters" -> com.smartscript.platform.content.service.AiPrompts.BLUEPRINT_CHARACTERS;
            case "items" -> com.smartscript.platform.content.service.AiPrompts.BLUEPRINT_ITEMS;
            case "relations" -> com.smartscript.platform.content.service.AiPrompts.BLUEPRINT_RELATIONS;
            default -> throw new IllegalArgumentException("未知作品资料类型");
        };
        return promptText(key, Map.of());
    }

    /** 库内可编辑提示词优先，缺配置时回落内置默认。 */
    private String promptText(String key, Map<String, String> vars)
    {
        return promptService == null
                ? com.smartscript.platform.content.service.AiPrompts.renderDefault(key, vars)
                : promptService.render(key, vars);
    }

    private record Generated(ObjectNode blueprint, int tokens, String model, boolean truncated) { }
}
