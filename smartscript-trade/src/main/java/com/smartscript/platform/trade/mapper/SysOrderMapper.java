package com.smartscript.platform.trade.mapper;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;
import com.smartscript.platform.trade.domain.SysOrder;

public interface SysOrderMapper
{
    List<SysOrder> selectOrderList(SysOrder order);
    List<Map<String, Object>> selectBuyerActivity(@Param("buyerId") Long buyerId);
    List<Map<String, Object>> selectBuyerPurchases(@Param("buyerId") Long buyerId, @Param("filters") Map<String, Object> filters);
    Map<String, Object> selectBuyerPurchaseCounts(@Param("buyerId") Long buyerId);
    List<String> selectBuyerPurchaseCategories(@Param("buyerId") Long buyerId);
    SysOrder selectOrderById(Long orderId);
    SysOrder selectOrderByInquiryId(Long inquiryId);
    List<SysOrder> selectAuthorizationHistoryByWorkId(Long workId);
    int insertOrder(SysOrder order);
    int updateOrder(SysOrder order);
}
