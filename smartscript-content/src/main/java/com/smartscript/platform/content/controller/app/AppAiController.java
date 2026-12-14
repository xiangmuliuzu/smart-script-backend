package com.smartscript.platform.content.controller.app;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.ConcurrentModificationException;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import com.ruoyi.common.exception.ServiceException;
import com.smartscript.platform.api.AppApiResponse;
import com.smartscript.platform.content.dto.AppAiOutlineRequest;
import com.smartscript.platform.content.dto.AppAiOutlineRecordItem;
import com.smartscript.platform.content.dto.AppAiOutlineResult;
import com.smartscript.platform.content.dto.AppAiPolishRequest;
import com.smartscript.platform.content.dto.AppAiStoryboardRequest;
import com.smartscript.platform.content.dto.AppAiStoryboardResult;
import com.smartscript.platform.content.dto.AppAiWriteRecordItem;
import com.smartscript.platform.content.dto.AppAiWriteRequest;
import com.smartscript.platform.content.dto.AppAiWriteResult;
import com.smartscript.platform.content.dto.AppPageResult;
import com.smartscript.platform.content.exception.AiQuotaInsufficientException;
import com.smartscript.platform.content.exception.AiServiceUnavailableException;
import com.smartscript.platform.content.service.AiPrompts;
import com.smartscript.platform.content.service.AiPromptService;
import com.smartscript.platform.content.service.IAiSkillService;
import com.smartscript.platform.content.service.IAiWriteService;
import com.smartscript.platform.identity.IdentityProvider;
import com.smartscript.platform.content.service.impl.BlueprintService;
import com.smartscript.platform.content.service.impl.ChapterDraftService;
import com.smartscript.platform.content.service.impl.GalleryAssetService;

/**
 * App AI 辅助创作（B 模块，接口文档 2.9.10~2.9.13 表2-120 ~ 表2-123）。
 *
 * 鉴权：全部为 App 私有接口，需 App Access Token。四路径均落在
 * {@code /api/v1/content/ai/**}，未登记 App 凭证域白名单，自动走 authenticated，
 * 因此**无需改动白名单**，与书城公开 GET 也不冲突。
 *
 * 路径映射：文档写的是 /api/ai/write、/api/ai/polish、/api/ai/write-records、/api/ai/outline，
 * B 模块既有接口统一收拢在 App 凭证域 /api/v1/content/** 下（见 AppAuthSecurityConfig.APP_PATH_PREFIXES），
 * 故落此前缀：
 *   2.9.10 POST /api/v1/content/ai/write
 *   2.9.11 POST /api/v1/content/ai/polish
 *   2.9.12 GET  /api/v1/content/ai/write-records
 *   2.9.13 POST /api/v1/content/ai/outline
 *
 * 降级策略：生成内容一律来自外部 AI 服务，服务不可用时返回 **HTTP 200 + code 503 + 明确文案**，
 * 与本模块其它接口统一走 App 信封，**绝不返回编造内容**。
 *
 * 字段口径：入参兼容文档的 snake_case（work_id）与模块内既有 camelCase（workId）两种写法；
 * 出参沿用 B 模块 App 契约的 camelCase（content / recordId / requestNo / quotaUsed）。
 *
 * @author xiangsipeng
 */
@RestController
@RequestMapping("/api/v1/content/ai")
public class AppAiController
{
    /** 入参非法 */
    private static final int CODE_BAD_REQUEST = 400;

    /** AI 服务不可用 */
    private static final int CODE_SERVICE_UNAVAILABLE = 503;

    private final IAiWriteService aiWriteService;
    private final BlueprintService blueprints;
    private final ChapterDraftService chapters;
    private final AiPromptService aiPromptService;
    private final GalleryAssetService galleryAssetService;
    private final com.smartscript.platform.content.service.impl.AiImageService imageService;

    /** 用户级 skill 定制（只影响当前登录人，不改公司基线） */
    @Autowired
    private IAiSkillService aiSkillService;

    @Autowired
    private IdentityProvider identityProvider;

    public AppAiController(IAiWriteService aiWriteService, BlueprintService blueprints, ChapterDraftService chapters,
            AiPromptService aiPromptService, GalleryAssetService galleryAssetService,
            com.smartscript.platform.content.service.impl.AiImageService imageService)
    {
        this.aiWriteService = aiWriteService;
        this.blueprints = blueprints;
        this.chapters = chapters;
        this.aiPromptService = aiPromptService;
        this.galleryAssetService = galleryAssetService;
        this.imageService = imageService;
    }

    @PostMapping(value = "/blueprint/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> generateBlueprint(@RequestBody(required = false) BlueprintService.Request body,
            HttpServletRequest request)
    {
        return streamResponse(request, (stage, delta) -> blueprints.generate(body, stage, delta).toString());
    }

    @GetMapping("/blueprint/{sessionId}")
    public AppApiResponse<Map<String, Object>> getBlueprint(@PathVariable Long sessionId)
    {
        return structuredResponse(() -> blueprints.get(sessionId));
    }

    @PreAuthorize("@contentAuthorAccess.allowed()")
    @PostMapping("/blueprint/jobs")
    public AppApiResponse<Map<String, String>> startBlueprintJob(@RequestBody(required = false) BlueprintService.Request body)
    {
        return structuredResponse(() -> Map.of("sessionId", blueprints.startJob(body).toString()));
    }

    @GetMapping("/blueprint/jobs")
    public AppApiResponse<List<Map<String, Object>>> listBlueprintJobs()
    {
        return structuredResponse(blueprints::listJobs);
    }

    @GetMapping("/blueprint/jobs/{sessionId}")
    public AppApiResponse<Map<String, Object>> getBlueprintJob(@PathVariable Long sessionId)
    {
        return structuredResponse(() -> blueprints.getJob(sessionId));
    }

    @PostMapping(value = "/blueprint/regenerate", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> regenerateBlueprint(@RequestBody(required = false) BlueprintService.RegenerateRequest body,
            HttpServletRequest request)
    {
        return streamResponse(request, (stage, delta) -> blueprints.regenerate(body, stage, delta).toString());
    }

    @PreAuthorize("@contentAuthorAccess.allowed()")
    @PostMapping("/blueprint/{sessionId}/confirm")
    public AppApiResponse<Map<String, Long>> confirmBlueprint(@PathVariable Long sessionId)
    {
        return structuredResponse(() -> Map.of("workId", blueprints.confirm(sessionId)));
    }

    /**
     * 写回作品资料里的图片地址（生成图转存服务器后按 key 合并进 blueprint JSON）。
     *
     * @param sessionId Blueprint 会话ID
     * @param body {characters: {key: {threeViewUrls, portraitUrl, name?}}, items: {key: {imageUrl, name?}}}
     * @return data = {sessionId, status, updatedAt, blueprint}；会话不存在 404，地址非法 400
     */
    @PutMapping("/blueprint/{sessionId}/media")
    public AppApiResponse<Map<String, Object>> saveBlueprintMedia(@PathVariable Long sessionId,
            @RequestBody(required = false) Map<String, Object> body)
    {
        return structuredResponse(() -> blueprints.saveMedia(sessionId, body));
    }

    /**
     * 按作品写回图片资料（作品没有 AI 起稿会话时）：以台账为准还原资料并合并图片。
     *
     * @param workId 作品ID
     * @param body 同 {@link #saveBlueprintMedia} 的 media 结构
     * @return data = {sessionId, status, updatedAt, blueprint}
     */
    @PutMapping("/works/{workId}/blueprint/media")
    public AppApiResponse<Map<String, Object>> saveBlueprintMediaForWork(@PathVariable Long workId,
            @RequestBody(required = false) Map<String, Object> body)
    {
        return structuredResponse(() -> blueprints.saveMediaForWork(workId, body));
    }

    @PostMapping(value = "/chapter-draft/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> draftChapter(@RequestBody(required = false) ChapterDraftService.Request body,
            HttpServletRequest request)
    {
        return streamResponse(request, delta -> chapters.draft(body, delta).toString());
    }

    @PostMapping("/chapter-meta")
    public AppApiResponse<Map<String, Object>> generateChapterMeta(@RequestBody(required = false) ChapterDraftService.Request body)
    {
        return structuredResponse(() -> chapters.generateMeta(body));
    }

    static <T> AppApiResponse<T> structuredResponse(Supplier<T> action)
    {
        try
        {
            return AppApiResponse.ok(action.get());
        }
        catch (AiQuotaInsufficientException | IllegalArgumentException | ServiceException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (NoSuchElementException e)
        {
            return AppApiResponse.fail(404, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(403, e.getMessage());
        }
        catch (AiServiceUnavailableException e)
        {
            return AppApiResponse.fail(CODE_SERVICE_UNAVAILABLE, e.getMessage());
        }
    }

    /**
     * AI 写作（2.9.10）
     *
     * @param body 请求体 {prompt 必填, type 可选, work_id 可选}
     * @return data = {content, recordId}；prompt 为空 400；AI 服务不可用 503
     */
    @PostMapping("/write")
    public AppApiResponse<AppAiWriteResult> write(@RequestBody(required = false) Map<String, Object> body)
    {
        String prompt = trimToNull(asString(body, "prompt"));
        if (prompt == null)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, "提示词不能为空，请填写后重试");
        }
        AppAiWriteRequest request = new AppAiWriteRequest();
        request.setPrompt(prompt);
        request.setType(trimToNull(asString(body, "type")));
        request.setWorkId(asLong(body, "work_id", "workId"));
        request.setSkillId(asLong(body, "skill_id", "skillId"));
        request.setModel(trimToNull(asString(body, "model")));
        try
        {
            return AppApiResponse.ok(aiWriteService.write(request));
        }
        catch (AiQuotaInsufficientException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (AiServiceUnavailableException e)
        {
            return AppApiResponse.fail(CODE_SERVICE_UNAVAILABLE, e.getMessage());
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * 本章摘要 + 台账回写（方案 2）
     *
     * 正文定稿后单独调用一次：读本集正文（前端刚插入、未保存时可传 content），
     * AI 产出「本章摘要 + 七类台账更新」，后端写 sys_work_chapter.summary 并合并
     * sys_work_ledger；正文不发生任何改动。成功才扣积分。
     *
     * @param body {workId 必填, chapterId 必填, content 可选, model 可选}
     * @return data = {summary, ledgerUpdated, recordId, tokens}
     */
    @PostMapping("/chapter-summary")
    public AppApiResponse<Map<String, Object>> chapterSummary(@RequestBody(required = false) Map<String, Object> body)
    {
        Long workId = asLong(body, "work_id", "workId");
        Long chapterId = asLong(body, "chapter_id", "chapterId");
        if (workId == null || chapterId == null)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, "缺少作品或章节标识");
        }
        try
        {
            return AppApiResponse.ok(aiWriteService.summarizeChapter(workId, chapterId,
                    asString(body, "content"), trimToNull(asString(body, "model"))));
        }
        catch (AiQuotaInsufficientException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (AiServiceUnavailableException e)
        {
            return AppApiResponse.fail(CODE_SERVICE_UNAVAILABLE, e.getMessage());
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * 每集连贯性验收（50 集线性结构：生成后跑一次小调用）。
     *
     * 固定 5 项判定（人物/因果/连续性/伏笔/结构），≥4 项无 fail 视为通过；
     * 只判定不改写，结果落 sys_chapter_review。
     *
     * @param body {workId 必填, chapterId 必填, content 可选, model 可选}
     * @return data = {pass, score, issues, recordId, tokens}
     */
    @PostMapping("/chapter-review")
    public AppApiResponse<Map<String, Object>> chapterReview(@RequestBody(required = false) Map<String, Object> body)
    {
        Long workId = asLong(body, "work_id", "workId");
        Long chapterId = asLong(body, "chapter_id", "chapterId");
        if (workId == null || chapterId == null)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, "缺少作品或章节标识");
        }
        try
        {
            return AppApiResponse.ok(aiWriteService.reviewChapter(workId, chapterId,
                    asString(body, "content"), trimToNull(asString(body, "model"))));
        }
        catch (AiQuotaInsufficientException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (AiServiceUnavailableException e)
        {
            return AppApiResponse.fail(CODE_SERVICE_UNAVAILABLE, e.getMessage());
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * 生成卷级状态快照（每 10 集一卷，覆盖式当前值）。
     *
     * @param body {workId 必填, volumeNo 可选（默认 1）, model 可选}
     * @return data = {volumeNo, episodeStart, episodeEnd, snapshot, recordId, tokens}
     */
    @PostMapping("/volume-snapshot")
    public AppApiResponse<Map<String, Object>> volumeSnapshot(@RequestBody(required = false) Map<String, Object> body)
    {
        Long workId = asLong(body, "work_id", "workId");
        if (workId == null)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, "缺少作品标识");
        }
        Long volumeNo = asLong(body, "volume_no", "volumeNo");
        try
        {
            return AppApiResponse.ok(aiWriteService.buildVolumeSnapshot(workId,
                    volumeNo == null ? null : volumeNo.intValue(), trimToNull(asString(body, "model"))));
        }
        catch (AiQuotaInsufficientException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (AiServiceUnavailableException e)
        {
            return AppApiResponse.fail(CODE_SERVICE_UNAVAILABLE, e.getMessage());
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * AI 润色（2.9.11）
     *
     * @param body 请求体 {content 必填, style 可选}
     * @return data = {content, recordId}；content 为空 400；AI 服务不可用 503
     */
    @PostMapping("/polish")
    public AppApiResponse<AppAiWriteResult> polish(@RequestBody(required = false) Map<String, Object> body)
    {
        String content = trimToNull(asString(body, "content"));
        if (content == null)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, "内容不能为空，请填写后重试");
        }
        AppAiPolishRequest request = new AppAiPolishRequest();
        request.setContent(content);
        request.setStyle(trimToNull(asString(body, "style")));
        request.setSkillId(asLong(body, "skill_id", "skillId"));
        request.setModel(trimToNull(asString(body, "model")));
        try
        {
            return AppApiResponse.ok(aiWriteService.polish(request));
        }
        catch (AiQuotaInsufficientException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (AiServiceUnavailableException e)
        {
            return AppApiResponse.fail(CODE_SERVICE_UNAVAILABLE, e.getMessage());
        }
    }

    /**
     * AI 写作记录（2.9.12，分页）
     *
     * @param page     页码（可选，默认 1）
     * @param pageSize 每页条数（可选，默认 20，上限 50）
     * @return data = {total, list}；仅当前登录身份的记录
     */
    @GetMapping("/write-records")
    public AppApiResponse<AppPageResult<AppAiWriteRecordItem>> writeRecords(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageSize)
    {
        int pageNum = page == null ? 1 : page;
        int size = pageSize == null ? 20 : pageSize;
        return AppApiResponse.ok(aiWriteService.pageWriteRecords(pageNum, size));
    }

    /**
     * 删除本人的 AI 记录（批量）
     *
     * @param body {recordIds: [1,2,3]}，只删除当前登录用户自己的记录
     * @return data = 实际删除条数
     */
    @DeleteMapping("/write-records")
    public AppApiResponse<Integer> deleteWriteRecords(@RequestBody(required = false) Map<String, Object> body)
    {
        List<Long> ids = new java.util.ArrayList<>();
        Object raw = body == null ? null : body.get("recordIds");
        if (raw instanceof List<?> list)
        {
            for (Object item : list)
            {
                Long id = asPositiveLong(item);
                if (id != null)
                {
                    ids.add(id);
                }
                // 非法ID直接忽略，不因单条脏数据拒绝整批删除。
            }
        }
        return AppApiResponse.ok(aiWriteService.deleteWriteRecords(ids));
    }

    /** 请求体里的 ID 可能是数字、字符串或小数；只接受正整数，其余忽略。 */
    private static Long asPositiveLong(Object item)
    {
        if (item instanceof Number number)
        {
            long value = number.longValue();
            return value > 0 && value == number.doubleValue() ? value : null;
        }
        if (item instanceof String text)
        {
            try
            {
                long value = Long.parseLong(text.trim());
                return value > 0 ? value : null;
            }
            catch (NumberFormatException ignored)
            {
                return null;
            }
        }
        return null;
    }

    /**
     * 导演(skill) 列表（E 模块）
     *
     * 返回全部正常状态的 skill 轻量信息（id / skillName / fileName），
     * 供 PC 用户端 / App 端 AI 调用页的「导演(skill)选择」下拉使用。
     *
     * @return data = [{id, skillName, fileName}, ...]
     */
    @GetMapping("/skills")
    public AppApiResponse<List<Map<String, Object>>> skills()
    {
        List<Map<String, Object>> list = aiWriteService.listEnabledSkills();
        return AppApiResponse.ok(list);
    }

    /**
     * 当前用户在某个 skill 上的文件清单（目录树数据源）。
     *
     * 返回公司基线文件 + 本人覆盖标记；baseChanged=true 表示公司原版在本人
     * 首次定制后更新过，前端据此提示「原版已更新」。
     */
    @GetMapping("/skills/{skillId}/files")
    public AppApiResponse<Map<String, Object>> skillFiles(@PathVariable("skillId") Long skillId)
    {
        Long userId = identityProvider.currentUserId();
        if (userId == null)
        {
            return AppApiResponse.fail(401, "请先登录后再查看 skill");
        }
        try
        {
            return AppApiResponse.ok(aiSkillService.listSkillFiles(skillId, userId));
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * 读取单个 skill 文件全文（本人覆盖优先），回带基线内容供对比/还原。
     */
    @GetMapping("/skills/{skillId}/file")
    public AppApiResponse<Map<String, Object>> skillFile(@PathVariable("skillId") Long skillId,
            @RequestParam(value = "path", required = false) String path)
    {
        Long userId = identityProvider.currentUserId();
        if (userId == null)
        {
            return AppApiResponse.fail(401, "请先登录后再查看 skill");
        }
        try
        {
            return AppApiResponse.ok(aiSkillService.readSkillFile(skillId, userId, path));
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * 保存对单个文件的修改（只写本人覆盖，不改公司基线）；入参 {path, content}。
     */
    @PutMapping("/skills/{skillId}/file")
    public AppApiResponse<Map<String, Object>> saveSkillFile(@PathVariable("skillId") Long skillId,
            @RequestBody(required = false) Map<String, Object> body)
    {
        Long userId = identityProvider.currentUserId();
        if (userId == null)
        {
            return AppApiResponse.fail(401, "请先登录后再保存 skill");
        }
        String path = trimToNull(asString(body, "path"));
        if (path == null)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, "文件路径不能为空");
        }
        String content = asString(body, "content");
        if (content == null)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, "文件内容不能为空");
        }
        try
        {
            return AppApiResponse.ok(aiSkillService.saveSkillFile(skillId, userId, path, content));
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * 还原单个文件为公司当前基线；query 参数 path。
     */
    @DeleteMapping("/skills/{skillId}/file")
    public AppApiResponse<Map<String, Object>> revertSkillFile(@PathVariable("skillId") Long skillId,
            @RequestParam(value = "path", required = false) String path,
            @RequestBody(required = false) Map<String, Object> body)
    {
        Long userId = identityProvider.currentUserId();
        if (userId == null)
        {
            return AppApiResponse.fail(401, "请先登录后再还原 skill");
        }
        String target = trimToNull(path);
        if (target == null)
        {
            target = trimToNull(asString(body, "path"));
        }
        if (target == null)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, "文件路径不能为空");
        }
        try
        {
            return AppApiResponse.ok(aiSkillService.revertSkillFile(skillId, userId, target));
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * 整包还原：删除本人对该 skill 的全部覆盖，回到公司当前基线。
     */
    @DeleteMapping("/skills/{skillId}/override")
    public AppApiResponse<Map<String, Object>> revertSkill(@PathVariable("skillId") Long skillId)
    {
        Long userId = identityProvider.currentUserId();
        if (userId == null)
        {
            return AppApiResponse.fail(401, "请先登录后再还原 skill");
        }
        try
        {
            return AppApiResponse.ok(aiSkillService.revertSkill(skillId, userId));
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * 用户端可选模型列表（E 模块）
     *
     * 返回启用渠道的 {channelId, channelName, provider, channelType, models, defaultModel}
     * （不含 apiKey），供 PC 用户端 / App 端 AI 调用页「模型选择」下拉使用。
     * type=text（缺省，生文功能与不传参数的旧客户端都走它）/ type=image（生图渠道）/
     * type=all（不限用途）。生文场景（大纲、正文等）不得出现生图渠道。
     *
     * @return data = [{channelId, channelName, provider, channelType, models: [...], defaultModel}, ...]
     */
    @GetMapping("/models")
    public AppApiResponse<List<Map<String, Object>>> models(
            @RequestParam(value = "type", required = false, defaultValue = "text") String type)
    {
        String channelType = "all".equalsIgnoreCase(type) ? null : type;
        List<Map<String, Object>> list = aiWriteService.listEnabledModels(channelType);
        return AppApiResponse.ok(list);
    }

    /**
     * 分镜风格模板（管理端「提示词配置」可编辑，创作者端只能选用）。
     *
     * @return data = [{key, name, content}, ...]；电影感 / MV / 日式动画 / 纪实 / 悬疑
     */
    @GetMapping("/storyboard-styles")
    public AppApiResponse<List<Map<String, Object>>> storyboardStyles()
    {
        List<Map<String, Object>> list = new java.util.ArrayList<>();
        for (String key : new String[] {
                AiPrompts.STORYBOARD_STYLE_DEFAULT, AiPrompts.STORYBOARD_STYLE_MV,
                AiPrompts.STORYBOARD_STYLE_ANIME, AiPrompts.STORYBOARD_STYLE_DOCUMENTARY,
                AiPrompts.STORYBOARD_STYLE_SUSPENSE })
        {
            AiPrompts.Def def = AiPrompts.def(key);
            if (def == null)
            {
                continue;
            }
            list.add(Map.of(
                    "key", key,
                    "name", def.getName().replace("分镜风格·", ""),
                    "content", aiPromptService.template(key)));
        }
        return AppApiResponse.ok(list);
    }

    /**
     * AI 生图提示词模板（供创作者端运行时取词，管理端「提示词配置」可编辑）。
     *
     * 只返回生图链路需要的 ai.image.* 分组，取当前生效模板原文（库内 status=0 优先，
     * 缺失/停用回落内置默认）；占位符 {{name}} 原样下发，由前端渲染填充。
     *
     * @param styleId 可选画风编号；传入时返回该画风的提示词组（仅已配置 key），
     *                未配置或画风停用时返回空列表，由前端回落默认组
     * @return data = [{promptKey, variables, content}, ...]
     */
    @GetMapping("/image-prompts")
    public AppApiResponse<List<Map<String, Object>>> imagePrompts(
            @RequestParam(required = false) Long styleId)
    {
        if (styleId != null && styleId > 0)
        {
            List<Map<String, Object>> styleRows = new java.util.ArrayList<>();
            for (Map<String, Object> row : galleryAssetService.listStylePrompts(styleId))
            {
                String key = String.valueOf(row.get("promptKey"));
                AiPrompts.Def def = AiPrompts.def(key);
                if (def == null)
                {
                    continue;
                }
                styleRows.add(Map.of(
                        "promptKey", key,
                        "variables", def.getVariables() == null ? "" : def.getVariables(),
                        "content", String.valueOf(row.get("content"))));
            }
            return AppApiResponse.ok(styleRows);
        }
        List<Map<String, Object>> list = new java.util.ArrayList<>();
        for (String key : new String[] {
                AiPrompts.IMAGE_CHARACTER_FRONT, AiPrompts.IMAGE_CHARACTER_REF,
                AiPrompts.IMAGE_ITEM_FRONT, AiPrompts.IMAGE_ITEM_REF, AiPrompts.IMAGE_COVER,
                AiPrompts.IMAGE_CHARACTER_NEGATIVE, AiPrompts.IMAGE_ITEM_NEGATIVE, AiPrompts.IMAGE_COVER_NEGATIVE })
        {
            AiPrompts.Def def = AiPrompts.def(key);
            if (def == null)
            {
                continue;
            }
            list.add(Map.of(
                    "promptKey", key,
                    "variables", def.getVariables() == null ? "" : def.getVariables(),
                    "content", aiPromptService.template(key)));
        }
        return AppApiResponse.ok(list);
    }

    /**
     * 生图画风列表（管理端自建，仅启用项），供三视图生成时选择提示词组。
     *
     * @return data = [{styleId, styleName}, ...]，按 sort 升序
     */
    @GetMapping("/image-styles")
    public AppApiResponse<List<Map<String, Object>>> imageStyles()
    {
        return AppApiResponse.ok(galleryAssetService.listEnabledStyles());
    }

    /**
     * 图库免费素材（人物三视图，一组三张），供创作者端「从图库选择」使用，不产生 AI 调用、不扣积分。
     *
     * @param style    可选风格筛选：2d / 3d_anime / photorealistic / semi_realistic
     * @param keyword  可选名称模糊搜索
     * @param page     页码（默认 1）
     * @param pageSize 每页条数（默认 20，上限 100）
     * @return data = {total, list:[{id, name, style, views: {front, side, back}}, ...]}；total 只统计三视角齐全的组
     */
    @GetMapping("/gallery-assets")
    public AppApiResponse<AppPageResult<Map<String, Object>>> galleryAssets(
            @RequestParam(required = false) String style,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false, defaultValue = "1") int page,
            @RequestParam(required = false, defaultValue = "20") int pageSize)
    {
        return structuredResponse(() -> galleryAssetService.listCharacterAssets(style, keyword, page, pageSize));
    }

    /**
     * AI 生图代理：服务端调方舟 Seedream 并把结果转存 /profile（App / PC 共用）。
     *
     * 密钥只在 sys_ai_channel 渠道配置里，客户端不接触；arkUrl 为方舟直链（24h 失效，
     * 图生图续链可用），url 是转存后的永久相对地址，客户端按 MEDIA/BASE 域名解析。
     *
     * @param body {prompt 必填, negativePrompt/negative_prompt 可选, size 可选(默认 2K),
     *             refs 可选(≤4 张：http(s)/data:image//profile 相对地址),
     *             model 可选, channelId 可选}
     * @return data = {url, arkUrl, model}；提示词为空 400；渠道未配置/方舟失败 503
     */
    @PostMapping("/generate-image")
    @SuppressWarnings("unchecked")
    public AppApiResponse<Map<String, Object>> generateImage(@RequestBody(required = false) Map<String, Object> body)
    {
        String prompt = trimToNull(asString(body, "prompt"));
        String negative = trimToNull(asString(body, "negativePrompt", "negative_prompt"));
        String size = trimToNull(asString(body, "size"));
        String model = trimToNull(asString(body, "model"));
        Long channelId = asLong(body, "channelId", "channel_id");
        List<String> refs = List.of();
        Object rawRefs = body == null ? null : body.get("refs");
        if (rawRefs instanceof List<?> list)
        {
            refs = list.stream().filter(java.util.Objects::nonNull).map(String::valueOf).toList();
        }
        final List<String> refList = refs;
        return structuredResponse(() -> imageService.generate(prompt, negative, size, refList, model, channelId));
    }

    /**
     * AI 大纲请求记录（分页）
     *
     * @param page     页码（可选，默认 1）
     * @param pageSize 每页条数（可选，默认 20，上限 50）
     * @return data = {total, list}；仅当前登录身份的大纲请求记录
     */
    @GetMapping("/outline-records")
    public AppApiResponse<AppPageResult<AppAiOutlineRecordItem>> outlineRecords(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageSize)
    {
        int pageNum = page == null ? 1 : page;
        int size = pageSize == null ? 20 : pageSize;
        return AppApiResponse.ok(aiWriteService.pageOutlineRecords(pageNum, size));
    }

    /**
     * AI 写作（流式，SSE 打字机输出）。
     *
     * 协议：text/event-stream，逐块发送 {@code data: {"delta":"..."}}，
     * 结束时发送 {@code data: {"done":true,"recordId":..}}；中途失败发送
     * {@code event:error} 携带 code/message；次数不足同样以错误事件返回。
     *
     * @param body 请求体 {prompt 必填, type 可选, work_id 可选}
     */
    @PostMapping(value = "/write/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> writeStream(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest servletRequest)
    {
        String prompt = trimToNull(asString(body, "prompt"));
        AppAiWriteRequest request = new AppAiWriteRequest();
        request.setPrompt(prompt);
        request.setType(trimToNull(asString(body, "type")));
        request.setWorkId(asLong(body, "work_id", "workId"));
        request.setSkillId(asLong(body, "skill_id", "skillId"));
        request.setModel(trimToNull(asString(body, "model")));
        return streamResponse(servletRequest, delta -> {
            if (prompt == null) throw new IllegalArgumentException("提示词不能为空，请填写后重试");
            AppAiWriteResult result = aiWriteService.writeStream(request, delta);
            return "{\"done\":true,\"recordId\":" + result.getRecordId() + ",\"truncated\":"
                    + result.isTruncated() + "}";
        });
    }

    @PostMapping(value = "/polish/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> polishStream(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest servletRequest)
    {
        String content = trimToNull(asString(body, "content"));
        AppAiPolishRequest request = new AppAiPolishRequest();
        request.setContent(content);
        request.setStyle(trimToNull(asString(body, "style")));
        request.setSkillId(asLong(body, "skill_id", "skillId"));
        request.setModel(trimToNull(asString(body, "model")));
        return streamResponse(servletRequest, delta -> {
            if (content == null) throw new IllegalArgumentException("内容不能为空，请填写后重试");
            AppAiWriteResult result = aiWriteService.polishStream(request, delta);
            return "{\"done\":true,\"recordId\":" + result.getRecordId() + ",\"truncated\":"
                    + result.isTruncated() + "}";
        });
    }

    @PostMapping(value = "/outline/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> outlineStream(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest servletRequest)
    {
        AppAiOutlineRequest request = new AppAiOutlineRequest();
        request.setInspiration(trimToNull(asString(body, "inspiration")));
        request.setGenre(trimToNull(asString(body, "genre")));
        request.setStyle(trimToNull(asString(body, "style")));
        request.setWorkId(asLong(body, "work_id", "workId"));
        request.setSkillId(asLong(body, "skill_id", "skillId"));
        request.setModel(trimToNull(asString(body, "model")));
        return streamResponse(servletRequest, delta -> {
            AppAiOutlineResult result = aiWriteService.outlineStream(request, delta);
            return "{\"done\":true,\"quotaUsed\":" + result.getQuotaUsed() + ",\"requestNo\":"
                    + jsonEscape(result.getRequestNo() == null ? "" : result.getRequestNo())
                    + ",\"truncated\":" + result.isTruncated()
                    + ",\"content\":" + jsonEscape(result.getContent() == null ? "" : result.getContent())
                    + "}";
        });
    }

    /** MVC 在异步任务中执行生成，并传递请求和安全上下文；每个事件立即 flush。 */
    private ResponseEntity<StreamingResponseBody> streamResponse(HttpServletRequest request,
            Function<Consumer<String>, String> generate)
    {
        return streamResponse(request, (stage, delta) -> generate.apply(delta));
    }

    private ResponseEntity<StreamingResponseBody> streamResponse(HttpServletRequest request,
            BiFunction<Consumer<String>, Consumer<String>, String> generate)
    {
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                .header("Cache-Control", "no-cache, no-transform")
                .header("X-Accel-Buffering", "no")
                .body(output -> {
                    request.getAsyncContext().setTimeout(600_000L);
                    output.write(": connected\n\n".getBytes(StandardCharsets.UTF_8));
                    output.flush();
                    try
                    {
                        String done = generate.apply(stage -> sendEvent(output, "stage", "{\"stage\":" + jsonEscape(stage) + "}"),
                                delta -> sendEvent(output, "message",
                                "{\"delta\":" + jsonEscape(delta) + "}"));
                        sendEvent(output, "message", done);
                    }
                    catch (AiQuotaInsufficientException | IllegalArgumentException | ServiceException e)
                    {
                        sendError(output, CODE_BAD_REQUEST, e.getMessage());
                    }
                    catch (NoSuchElementException e)
                    {
                        sendError(output, 404, e.getMessage());
                    }
                    catch (ConcurrentModificationException e)
                    {
                        sendError(output, 409, e.getMessage());
                    }
                    catch (SecurityException e)
                    {
                        sendError(output, 403, e.getMessage());
                    }
                    catch (AiServiceUnavailableException e)
                    {
                        sendError(output, CODE_SERVICE_UNAVAILABLE, e.getMessage());
                    }
                    catch (UncheckedIOException e) { throw e.getCause(); }
                    catch (Exception e)
                    {
                        sendError(output, CODE_SERVICE_UNAVAILABLE, "AI 服务不可用，请稍后重试");
                    }
                });
    }

    private static void sendError(OutputStream output, int code, String message)
    {
        sendEvent(output, "error", "{\"code\":" + code + ",\"message\":" + jsonEscape(message) + "}");
    }

    private static void sendEvent(OutputStream output, String event, String json)
    {
        try
        {
            output.write(("event:" + event + "\ndata:" + json + "\n\n").getBytes(StandardCharsets.UTF_8));
            output.flush();
        }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    /** JSON 字符串转义（用于把增量文本嵌入 data 块）。 */
    private static String jsonEscape(String value)
    {
        StringBuilder sb = new StringBuilder();
        sb.append('"');
        for (int i = 0; i < value.length(); i++)
        {
            char c = value.charAt(i);
            switch (c)
            {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20)
                    {
                        sb.append(String.format("\\u%04x", (int) c));
                    }
                    else
                    {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    /**
     * AI 大纲生成（2.9.13）
     *
     * @param body 请求体 {inspiration, genre, style, work_id} 均可选
     * @return data = {outline, requestNo, quotaUsed}；AI 服务不可用 503
     */
    @PostMapping("/outline")
    public AppApiResponse<AppAiOutlineResult> outline(@RequestBody(required = false) Map<String, Object> body)
    {
        AppAiOutlineRequest request = new AppAiOutlineRequest();
        request.setInspiration(trimToNull(asString(body, "inspiration")));
        request.setGenre(trimToNull(asString(body, "genre")));
        request.setStyle(trimToNull(asString(body, "style")));
        request.setWorkId(asLong(body, "work_id", "workId"));
        request.setSkillId(asLong(body, "skill_id", "skillId"));
        request.setModel(trimToNull(asString(body, "model")));
        try
        {
            return AppApiResponse.ok(aiWriteService.outline(request));
        }
        catch (AiQuotaInsufficientException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (AiServiceUnavailableException e)
        {
            return AppApiResponse.fail(CODE_SERVICE_UNAVAILABLE, e.getMessage());
        }
    }

    /**
     * AI 分镜（E 模块）：剧本 → 分镜 一条龙。
     *
     * 入参 {script 必填, style 可选, work_id 可选, skill_id 可选}；
     * 产出可直接用于拍摄/出售的分镜脚本文本，支持导演(skill) 注入。
     *
     * @param body 请求体
     * @return data = {content, requestNo, quotaUsed}；script 为空 400；AI 服务不可用 503
     */
    @PostMapping("/storyboard")
    public AppApiResponse<AppAiStoryboardResult> storyboard(@RequestBody(required = false) Map<String, Object> body)
    {
        String script = trimToNull(asString(body, "script"));
        if (script == null)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, "剧本内容不能为空，请填写后重试");
        }
        AppAiStoryboardRequest request = new AppAiStoryboardRequest();
        request.setScript(script);
        request.setStyle(trimToNull(asString(body, "style")));
        request.setWorkId(asLong(body, "work_id", "workId"));
        request.setSkillId(asLong(body, "skill_id", "skillId"));
        request.setModel(trimToNull(asString(body, "model")));
        // 关联章节：前端回车标题（chapterTitle），后端据此锁定集号并归一化输出首行标题
        request.setChapterTitle(trimToNull(asString(body, "chapterTitle", "chapter_title")));
        // 分镜风格模板原文（创作者端选中风格后由服务端取模板再回传，管理端修改即时生效）
        request.setStylePrompt(trimToNull(asString(body, "stylePrompt", "style_prompt")));
        try
        {
            return AppApiResponse.ok(aiWriteService.storyboard(request));
        }
        catch (AiQuotaInsufficientException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (AiServiceUnavailableException e)
        {
            return AppApiResponse.fail(CODE_SERVICE_UNAVAILABLE, e.getMessage());
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * AI 分镜（流式，SSE 打字机输出）。
     *
     * 协议与写作/大纲流式一致：逐块 {@code data:{"delta":"..."}}，
     * 结束 {@code data:{"done":true,"requestNo":..,"quotaUsed":..,"truncated":..}}，
     * 失败 {@code event:error}。
     *
     * @param body 请求体 {script 必填, style 可选, work_id 可选, skill_id 可选}
     */
    @PostMapping(value = "/storyboard/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> storyboardStream(
            @RequestBody(required = false) Map<String, Object> body, HttpServletRequest servletRequest)
    {
        String script = trimToNull(asString(body, "script"));
        AppAiStoryboardRequest request = new AppAiStoryboardRequest();
        request.setScript(script);
        request.setStyle(trimToNull(asString(body, "style")));
        request.setWorkId(asLong(body, "work_id", "workId"));
        request.setSkillId(asLong(body, "skill_id", "skillId"));
        request.setModel(trimToNull(asString(body, "model")));
        // 关联章节：前端回车标题（chapterTitle），后端据此锁定集号并归一化输出首行标题
        request.setChapterTitle(trimToNull(asString(body, "chapterTitle", "chapter_title")));
        request.setStylePrompt(trimToNull(asString(body, "stylePrompt", "style_prompt")));
        return streamResponse(servletRequest, delta -> {
            if (script == null) throw new IllegalArgumentException("剧本内容不能为空，请填写后重试");
            AppAiStoryboardResult result = aiWriteService.storyboardStream(request, delta);
            return "{\"done\":true,\"quotaUsed\":" + result.getQuotaUsed() + ",\"requestNo\":"
                    + jsonEscape(result.getRequestNo() == null ? "" : result.getRequestNo())
                    + ",\"truncated\":" + result.isTruncated()
                    + ",\"content\":" + jsonEscape(result.getContent() == null ? "" : result.getContent()) + "}";
        });
    }

    /** 从请求体取字符串值（请求体可为 null）。 */
    private static String asString(Map<String, Object> body, String key)
    {
        return asString(body, new String[] { key });
    }

    /** 从请求体取字符串值，按 keys 顺序尝试（兼容 snake_case 与 camelCase）。 */
    private static String asString(Map<String, Object> body, String... keys)
    {
        if (body == null)
        {
            return null;
        }
        for (String key : keys)
        {
            Object raw = body.get(key);
            if (raw != null)
            {
                return raw instanceof String text ? text : String.valueOf(raw);
            }
        }
        return null;
    }

    /** 从请求体取整数型ID，按 keys 顺序尝试（兼容 snake_case 与 camelCase）。 */
    private static Long asLong(Map<String, Object> body, String... keys)
    {
        if (body == null)
        {
            return null;
        }
        for (String key : keys)
        {
            Object raw = body.get(key);
            if (raw instanceof Number number)
            {
                return number.longValue();
            }
            if (raw instanceof String text && !text.isBlank())
            {
                try
                {
                    return Long.valueOf(text.trim());
                }
                catch (NumberFormatException ignored)
                {
                    return null;
                }
            }
        }
        return null;
    }

    private static String trimToNull(String value)
    {
        if (value == null)
        {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
