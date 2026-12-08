package com.smartscript.platform.content.controller.app;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import com.smartscript.platform.api.AppApiResponse;
import com.smartscript.platform.content.domain.SysWorkChapter;
import com.smartscript.platform.content.domain.SysWorkReviewRecord;
import com.smartscript.platform.content.service.IAppUserWorkService;
import com.smartscript.platform.identity.IdentityProvider;

/**
 * PC 用户端「作品详情与审核流程」（A2，五人分工）。
 *
 * 路由前缀：/api/v1/users/me/works（分工文档锁定，A1 列表页经 workId 跳转进入）。
 * 鉴权：App 凭证域私有接口，需登录；用户 ID 只取自 {@link IdentityProvider}，
 *       不接受请求体传入；作品归属校验在服务层完成。
 * 返回：App 信封 {@link AppApiResponse}（{code, message, data}）。
 *
 * 状态机（小写口径）：draft/reviewing/revision/rejected/published。
 *
 * @author smartscript
 */
@RestController
@PreAuthorize("@contentAuthorAccess.allowed()")
@RequestMapping("/api/v1/users/me/works")
public class AppUserWorkController
{
    /** 未登录 */
    private static final int CODE_UNAUTHORIZED = 401;

    /** 参数/状态非法 */
    private static final int CODE_BAD_REQUEST = 400;

    /** 无权限/作品不存在（统一 404，避免探测） */
    private static final int CODE_NOT_FOUND = 404;

    private final IAppUserWorkService userWorkService;
    private final IdentityProvider identityProvider;

    public AppUserWorkController(IAppUserWorkService userWorkService, IdentityProvider identityProvider)
    {
        this.userWorkService = userWorkService;
        this.identityProvider = identityProvider;
    }

    /**
     * 我的作品列表（A1 工作台「我的作品」页；同时服务 App 端「我的作品」）
     *
     * 路径固定为 /works（Spring 优先匹配字面路径，不会与 /{workId} 冲突）。
     * status：all / draft / reviewing / revision / rejected / published，支持逗号多值
     *         （PC「待修改」传 revision,rejected）。
     * keyword：作品名称模糊；workType：作品类型精确。
     * 分页：不传 pageNum 返回纯数组（App 端契约不变）；传 pageNum 返回
     *       {total, pageNum, pageSize, list}（PC 分页）。
     */
    @GetMapping
    public AppApiResponse<?> list(@RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String workType,
            @RequestParam(required = false) String shelfStatus,
            @RequestParam(required = false) String editedFrom,
            @RequestParam(required = false) String editedThrough,
            @RequestParam(defaultValue = "false") boolean shelf,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer pageSize)
    {
        Long userId = requireLogin();
        try
        {
            if (pageNum == null)
            {
                return AppApiResponse.ok(userWorkService.listWorks(userId, status, keyword, workType));
            }
            return AppApiResponse.ok(userWorkService.pageWorks(userId, status, keyword, workType, shelfStatus,
                    editedFrom, editedThrough, shelf, pageNum, pageSize == null ? 10 : pageSize));
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    @GetMapping("/recent")
    public AppApiResponse<Map<String, Object>> recent(@RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize)
    {
        return AppApiResponse.ok(userWorkService.listRecentWorks(requireLogin(), pageNum, pageSize));
    }

    /**
     * 工作台作品统计（A1 工作台首页统计卡片）
     *
     * 返回 {workTotal, draftCount, reviewingCount, revisionCount, publishedCount}；
     * 其中 revisionCount（待修改）= revision + rejected。
     */
    @GetMapping("/statistics")
    public AppApiResponse<Map<String, Object>> statistics()
    {
        Long userId = requireLogin();
        return AppApiResponse.ok(userWorkService.workStatistics(userId));
    }

    /**
     * 作品详情（含章节目录、最近审核意见）
     */
    @GetMapping("/{workId}")
    public AppApiResponse<Map<String, Object>> detail(@PathVariable Long workId,
            @RequestParam(defaultValue = "true") boolean includeChapterContent,
            @RequestParam(required = false) Long editorChapterId)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(userWorkService.getWorkDetail(userId, workId, includeChapterContent, editorChapterId));
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    @GetMapping("/{workId}/chapters/{chapterId}")
    public AppApiResponse<SysWorkChapter> chapter(@PathVariable Long workId, @PathVariable Long chapterId)
    {
        try
        {
            return AppApiResponse.ok(userWorkService.getChapter(requireLogin(), workId, chapterId));
        }
        catch (IllegalArgumentException | SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, "章节不存在");
        }
    }

    /**
     * 修改作品基本信息（标题/简介/封面/标签/价格/交易类型/单集时长）
     *
     * 依据：接口文档 2.3.3 修改剧本信息，入参含 tagIds（Array&lt;Int&gt;，全量覆盖，最多 8 个）；
     * 标签墙体系下作品不再设置分类。
     */
    /**
     * 交易类型选项（字典 trade_license_type，管理端可增删改，创作者端只读）。
     *
     * @return data = [{value, label}, ...]，按字典排序
     */
    @GetMapping("/trade-types")
    public AppApiResponse<List<Map<String, Object>>> tradeTypes()
    {
        return AppApiResponse.ok(userWorkService.listTradeTypes());
    }

    @PutMapping("/{workId}")
    public AppApiResponse<Void> update(@PathVariable Long workId, @RequestBody Map<String, Object> body)
    {
        Long userId = requireLogin();
        try
        {
            userWorkService.updateWorkBase(userId, workId,
                    str(body.get("title")), str(body.get("summary")),
                    str(body.get("cover")), integerList(body.get("tagIds")), decimal(body.get("price")),
                    str(body.get("tradeType")), integer(body.get("channelId")),
                    AppRequestNumbers.positiveInt(body.get("duration"), "单集时长（秒）"));
            // 自定义授权定价档位优先：客户端整体提交 licensePrices（含名称/价格/排序）
            Object licensePricesRaw = body.get("licensePrices");
            if (licensePricesRaw instanceof List<?> rawList)
            {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> tiers = (List<Map<String, Object>>) rawList;
                userWorkService.updateWorkLicensePrices(userId, workId, tiers);
            }
            else
            {
                // 兼容旧客户端：三档授权价格任一下发时保存，未下发的档位保持原值
                BigDecimal priceNonExclusive = decimal(body.get("priceNonExclusive"));
                BigDecimal priceExclusive = decimal(body.get("priceExclusive"));
                BigDecimal priceAdaptation = decimal(body.get("priceAdaptation"));
                if (priceNonExclusive != null || priceExclusive != null || priceAdaptation != null)
                {
                    userWorkService.updateWorkPricing(userId, workId,
                            priceNonExclusive, priceExclusive, priceAdaptation);
                }
            }
            return AppApiResponse.ok();
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    /**
     * 提交审核（draft/revision/rejected → reviewing）
     */
    @PostMapping("/{workId}/submit")
    public AppApiResponse<Void> submit(@PathVariable Long workId)
    {
        Long userId = requireLogin();
        try
        {
            userWorkService.submitReview(userId, workId);
            return AppApiResponse.ok();
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    /**
     * 章节目录（含 content 全文）
     */
    @GetMapping("/{workId}/chapters")
    public AppApiResponse<List<SysWorkChapter>> chapters(@PathVariable Long workId)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(userWorkService.listChapters(userId, workId));
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    /**
     * 新增章节
     *
     * chapterNo 可选：显式传入时按该序号新建（已被占用返回 400，
     * 绝不覆盖旧章）；不传时追加到末尾。
     */
    @PostMapping("/{workId}/chapters")
    public AppApiResponse<SysWorkChapter> addChapter(@PathVariable Long workId,
            @RequestBody(required = false) Map<String, Object> body)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(userWorkService.addChapter(userId, workId,
                    AppRequestNumbers.positiveInt(body == null ? null : body.get("chapterNo"), "章节序号"),
                    str(body == null ? null : body.get("chapterTitle")),
                    str(body == null ? null : body.get("content")),
                    str(body == null ? null : body.get("summary")),
                    str(body == null ? null : body.get("isFree"))));
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    /**
     * 修改章节
     */
    @PutMapping("/{workId}/chapters/{chapterId}")
    public AppApiResponse<Void> updateChapter(@PathVariable Long workId, @PathVariable Long chapterId,
            @RequestBody Map<String, Object> body)
    {
        Long userId = requireLogin();
        try
        {
            userWorkService.updateChapter(userId, workId, chapterId,
                    str(body.get("chapterTitle")), str(body.get("content")), str(body.get("summary")),
                    str(body.get("isFree")));
            return AppApiResponse.ok();
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    /**
     * 删除章节
     */
    @DeleteMapping("/{workId}/chapters/{chapterId}")
    public AppApiResponse<Void> deleteChapter(@PathVariable Long workId, @PathVariable Long chapterId)
    {
        Long userId = requireLogin();
        try
        {
            userWorkService.deleteChapter(userId, workId, chapterId);
            return AppApiResponse.ok();
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (IllegalStateException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    /**
     * 审核记录（审核历史 + 管理员意见）
     */
    @GetMapping("/{workId}/review-records")
    public AppApiResponse<List<SysWorkReviewRecord>> reviewRecords(@PathVariable Long workId)
    {
        Long userId = requireLogin();
        try
        {
            return AppApiResponse.ok(userWorkService.listReviewRecords(userId, workId));
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    /**
     * 作者申请下架 / 重新上架作品
     * 下架无前置条件；重新上架要求最新审核为 approved 且 reject_reason 为空
     */
    @PutMapping("/{workId}/shelf")
    public AppApiResponse<Void> changeShelfStatus(
            @PathVariable Long workId,
            @RequestParam String status)
    {
        Long userId = requireLogin();
        try
        {
            userWorkService.changeShelfStatus(userId, workId, status);
            return AppApiResponse.ok();
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
        catch (SecurityException e)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // 私有辅助
    // ------------------------------------------------------------------

    private Long requireLogin()
    {
        Long userId = identityProvider.currentUserId();
        if (userId == null)
        {
            throw new com.smartscript.platform.content.exception.AppUserWorkUnauthorizedException();
        }
        return userId;
    }

    private String str(Object value)
    {
        return value == null ? null : value.toString();
    }

    private BigDecimal decimal(Object value)
    {
        if (value == null) return null;
        try
        {
            return new BigDecimal(value.toString());
        }
        catch (NumberFormatException e)
        {
            throw new IllegalArgumentException("定价格式不正确");
        }
    }

    private Integer integer(Object value)
    {
        if (value == null)
        {
            return null;
        }
        if (value instanceof Number n)
        {
            return n.intValue();
        }
        try
        {
            return Integer.parseInt(value.toString());
        }
        catch (NumberFormatException e)
        {
            return null;
        }
    }

    /**
     * 解析标签ID数组（接口文档 2.3.3 tagIds）。
     *
     * 字段缺失（null / 非数组）返回 null，表示「不下发 = 不改标签」；
     * 空数组返回空集合，表示「全量覆盖为空 = 清空标签」，二者语义不同不可合并。
     */
    private List<Integer> integerList(Object value)
    {
        if (!(value instanceof Collection<?> raw))
        {
            return null;
        }
        List<Integer> tagIds = new ArrayList<>();
        for (Object item : raw)
        {
            Integer tagId = integer(item);
            if (tagId != null)
            {
                tagIds.add(tagId);
            }
        }
        return tagIds;
    }
}
