package com.smartscript.platform.review.service;

import com.smartscript.platform.review.domain.ReviewRecord;

/**
 * 审核目标回写扩展点。
 *
 * 审核模块不认识具体业务域（作品、视频……）。业务模块实现本接口并在
 * {@link ReviewService#operateReview} 流转后接收回调，由审核模块按
 * {@link #targetType()} 路由。
 *
 * @author smartscript
 */
public interface ReviewTargetHandler {

    /** 本处理器负责的目标类型，如 "video"。 */
    String targetType();

    /**
     * 审核状态流转后的回写。
     *
     * @param record   流转前的审核记录
     * @param from     流转前状态
     * @param to       流转后状态
     * @param reviewId 审核记录 ID
     */
    void onReviewStatusChanged(ReviewRecord record, String from, String to, Long reviewId);
}
