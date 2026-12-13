package com.smartscript.platform.content.service;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import com.smartscript.platform.content.dto.AppPageResult;
import com.smartscript.platform.content.dto.copyright.AppCopyrightApplyRequest;
import com.smartscript.platform.content.dto.copyright.AppCopyrightFeeQuoteDto;
import com.smartscript.platform.content.dto.copyright.AppCopyrightPayOrderDto;
import com.smartscript.platform.content.dto.copyright.AppCopyrightResubmitRequest;

/**
 * 版权确权缴费：询价、建待支付单、支付成功后创建申请并提交第三方。
 */
public interface ICopyrightPayOrderService
{
    AppCopyrightFeeQuoteDto quoteFee(Long userId, Long workId, String copyrightCenter);

    AppCopyrightPayOrderDto createPayOrder(Long userId, AppCopyrightApplyRequest request);

    AppCopyrightPayOrderDto createResubmitPayOrder(Long userId, AppCopyrightResubmitRequest request);

    AppCopyrightPayOrderDto getPayOrder(Long payOrderId, Long userId);

    /** 批量按支付单ID提取快照中的 workType，供版权申请列表避免 N+1 查询。 */
    default Map<Long, String> selectWorkTypesByPayOrderIds(Long userId, Collection<Long> payOrderIds)
    {
        if (userId == null || payOrderIds == null || payOrderIds.isEmpty())
        {
            return Collections.emptyMap();
        }
        Map<Long, String> map = new java.util.HashMap<>();
        for (Long id : payOrderIds)
        {
            if (id != null && !map.containsKey(id))
            {
                AppCopyrightPayOrderDto order = getPayOrder(id, userId);
                if (order != null && order.getWorkType() != null)
                {
                    map.put(id, order.getWorkType());
                }
            }
        }
        return map;
    }

    /** 当前用户未关闭的待支付单（unpaid/paying）。 */
    AppPageResult<AppCopyrightPayOrderDto> pageOpenPayOrders(
            Long userId, String workName, int offset, int limit);

    /**
     * 临时直付（跳过支付宝沙箱）：标记已付 → 建申请 → 提交第三方。
     */
    Map<String, Object> directPay(Long payOrderId, Long userId);

    /** 支付成功回调：建申请 + 提交第三方（幂等）。 */
    Map<String, Object> fulfillPaidOrder(Long payOrderId, Long userId, String tradeNo);

    /** 关闭超时未支付单。 */
    void closeExpiredOrders();
}
