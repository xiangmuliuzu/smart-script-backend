package com.smartscript.platform.content.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import com.smartscript.platform.content.domain.SysWorkChapter;
import com.smartscript.platform.content.domain.SysWorkReviewRecord;

/**
 * PC 用户端「作品详情与审核流程」服务层（A2）
 *
 * 依据：五人分工 A2 + 附件5.1 数据库文档（sys_work / sys_work_chapter / sys_review_record）。
 * 状态机（小写口径，与现有数据库/审核模块一致）：
 *   draft（草稿）可编辑可提交；reviewing（审核中）只读；revision（待修改）可编辑可重新提交；
 *   rejected（已驳回）可编辑可重新提交；published（已上架）只读（修改需重新走审核流程）。
 *
 * @author smartscript
 */
public interface IAppUserWorkService
{
    /**
     * 作品详情（含章节目录、最近审核意见、作品标签）
     *
     * @param userId 当前用户ID（归属校验）
     * @param workId 作品ID
     * @return {work, tags, chapters, latestReview, blueprint?}
     */
    Map<String, Object> getWorkDetail(Long userId, Long workId);
    Map<String, Object> getWorkDetail(Long userId, Long workId, boolean includeChapterContent, Long editorChapterId);
    SysWorkChapter getChapter(Long userId, Long workId, Long chapterId);

    /**
     * 修改作品基本信息（标题/简介/封面/标签）
     *
 * 仅「审核中」锁定，其余状态（含审核通过）均可修改。
     *
     * @param userId  当前用户ID
     * @param workId  作品ID
     * @param title   作品标题（非空）
     * @param summary 作品简介
     * @param cover   封面地址（2.9.1 上传接口返回的 url；为空不更新）
     * @param tagIds  标签ID列表（接口文档 2.3.3：全量覆盖，最多 8 个；
     *                null = 不修改标签，空列表 = 清空标签）
     * @param channelId 所属频道（146 男频 / 147 女频；null = 不修改）
     * @param duration 单集时长（秒；null = 不修改）
     */
    /** 交易类型选项（字典 trade_license_type）。 */
    java.util.List<java.util.Map<String, Object>> listTradeTypes();

    void updateWorkBase(Long userId, Long workId, String title, String summary, String cover,
            List<Integer> tagIds, BigDecimal price, String tradeType, Integer channelId, Integer duration);

    /**
     * 保存作品三档授权价格（非独家 / 独家 / 改编）。
     *
     * 三档必须同时提供；写入后 sys_work.price 同步为三档最低价，
     * 兼容列表、榜单与旧详情展示。
     */
    void updateWorkPricing(Long userId, Long workId, BigDecimal priceNonExclusive,
            BigDecimal priceExclusive, BigDecimal priceAdaptation);

    /**
     * 全量保存作者自定义授权定价档位。
     *
     * 每项 {licenseKey?, licenseName, price}；内置三档 key 固定，新增档位服务端生成 c 开头的 key。
     * 内置档位价格同步回 sys_work 三列，sys_work.price 取全部档位最低价。
     */
    void updateWorkLicensePrices(Long userId, Long workId, List<java.util.Map<String, Object>> tiers);

    default void updateWorkBase(Long userId, Long workId, String title, String summary, String cover,
            List<Integer> tagIds, BigDecimal price, String tradeType, Integer channelId)
    {
        updateWorkBase(userId, workId, title, summary, cover, tagIds, price, tradeType, channelId, null);
    }

    /**
     * 兼容旧调用：不修改频道。
     */
    default void updateWorkBase(Long userId, Long workId, String title, String summary, String cover,
            List<Integer> tagIds, BigDecimal price, String tradeType)
    {
        updateWorkBase(userId, workId, title, summary, cover, tagIds, price, tradeType, null);
    }

    /**
     * 章节目录（含 content 全文，用户端编辑用）
     *
     * @param userId 当前用户ID
     * @param workId 作品ID
     * @return 章节集合（按 chapter_no 升序）
     */
    List<SysWorkChapter> listChapters(Long userId, Long workId);

    /**
     * 新增章节（仅 draft / revision / rejected 状态允许）
     *
     * 显式传入 chapterNo 时按该序号新建；序号已被占用则拒绝（绝不覆盖旧章）。
     * 不传 chapterNo 时按当前最大序号 + 1 追加，标题中的「第N集」不参与集号解析。
     *
     * @param userId       当前用户ID
     * @param workId       作品ID
     * @param chapterNo    章节序号（null = 追加到末尾）
     * @param chapterTitle 章节标题
     * @param content      章节内容
     * @param summary      章节摘要（本集一条，供后续续写注入；可为空）
     * @param isFree       免费试读标记（"0"/"1"，null 默认为 "0"）
     * @return 新增后的章节对象
     */
    SysWorkChapter addChapter(Long userId, Long workId, Integer chapterNo, String chapterTitle, String content,
            String summary, String isFree);

    /**
     * 兼容旧调用：不指定集号，追加到末尾。
     */
    default SysWorkChapter addChapter(Long userId, Long workId, String chapterTitle, String content,
            String summary, String isFree)
    {
        return addChapter(userId, workId, null, chapterTitle, content, summary, isFree);
    }

    /**
     * 后台生成队列专用：按显式集号复用/覆盖已有章节，不存在时按该集号新建。
     *
     * 与 {@link #addChapter} 不同，同序号已存在时直接覆盖（队列重跑同一集只保留一章），
     * 不抛「序号已存在」；页面先保存的分集空骨架同样会被复用回填。
     *
     * @param userId       当前用户ID
     * @param workId       作品ID
     * @param chapterNo    章节序号（必须大于 0）
     * @param chapterTitle 章节标题
     * @param content      章节内容
     * @param summary      章节摘要（可为空）
     * @param isFree       免费试读标记（"0"/"1"，null 默认为 "0"）
     * @return 复用/新建后的章节对象
     */
    SysWorkChapter upsertGeneratedChapter(Long userId, Long workId, int chapterNo, String chapterTitle,
            String content, String summary, String isFree);

    /**
     * 修改章节（仅 draft / revision / rejected 状态允许）
     *
     * @param userId       当前用户ID
     * @param workId       作品ID
     * @param chapterId    章节ID
     * @param chapterTitle 章节标题
     * @param content      章节内容
     * @param summary      章节摘要（本集一条；null 表示不修改，空串表示清空）
     * @param isFree       免费试读标记（"0"/"1"，null 不修改）
     */
    void updateChapter(Long userId, Long workId, Long chapterId, String chapterTitle, String content, String summary, String isFree);

    /**
     * 删除章节（仅 draft / revision / rejected 状态允许）
     *
     * @param userId    当前用户ID
     * @param workId    作品ID
     * @param chapterId 章节ID
     */
    void deleteChapter(Long userId, Long workId, Long chapterId);

    /**
     * 提交审核（draft/revision/rejected → reviewing）
     *
     * 审核中禁止重复提交；提交成功后写入 sys_review_record（status='pending'，target_type='work'）。
     *
     * @param userId 当前用户ID
     * @param workId 作品ID
     */
    void submitReview(Long userId, Long workId);

    /**
     * 审核记录（审核历史 + 管理员意见）
     *
     * @param userId 当前用户ID
     * @param workId 作品ID
     * @return 审核记录集合（按创建时间倒序）
     */
    List<SysWorkReviewRecord> listReviewRecords(Long userId, Long workId);

    /**
     * 我的作品列表（A1 工作台「我的作品」页；同时服务 App 端「我的作品」）
     *
     * 过滤口径：
     *   - statusFilter：all / draft / reviewing / revision / rejected / published，
     *     支持逗号分隔多值（如 PC「待修改」= revision,rejected）；null / 空 / all 表示全部。
     *   - keyword：作品标题模糊匹配（忽略大小写），null / 空表示不筛选。
     *   - workType：作品类型精确匹配，null / 空表示不筛选。
     *
     * @param userId       当前用户ID
     * @param statusFilter 状态过滤（支持逗号多值）
     * @param keyword      标题关键词（可空）
     * @param workType     作品类型（可空）
     * @return 作品列表（含派生 status、分类名、审核意见摘要、创建/更新时间），按更新时间倒序
     */
    List<Map<String, Object>> listWorks(Long userId, String statusFilter, String keyword, String workType);
    Map<String, Object> pageWorks(Long userId, String status, String keyword, String workType, String shelfStatus,
            String editedFrom, String editedThrough, boolean shelf, int pageNum, int pageSize);

    Map<String, Object> listRecentWorks(Long userId, int pageNum, int pageSize);

    /**
     * 工作台作品统计（A1 工作台首页统计卡片）
     *
     * 口径：「待修改」= revision + rejected（与 PC 作品列表「待修改」Tab 一致）。
     *
     * @param userId 当前用户ID
     * @return {workTotal, draftCount, reviewingCount, revisionCount, publishedCount}
     */
    Map<String, Object> workStatistics(Long userId);

    /**
     * 作者申请下架 / 重新上架作品
     *
     * - 下架（on_shelf → off_shelf）：只降低可见性，无前置条件，且不修改审核记录，
     *   因此作者可自助重新上架、免重审；
     * - 重新上架（off_shelf → on_shelf）：要求最新审核记录为 approved，
     *   且 reject_reason 为空（有值表示平台强制下架，须改完重新提交审核）。
     *
     * @param userId 当前用户ID
     * @param workId 作品ID
     * @param status 目标状态：on_shelf / off_shelf
     */
    void changeShelfStatus(Long userId, Long workId, String status);
}
