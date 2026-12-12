package com.smartscript.platform.trade.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Param;
import com.smartscript.platform.trade.domain.DemandSandboxPayment;

/**
 * C module: demand sandbox payment mapper (demand_sandbox_payment).
 * 记录需求任务的支付宝沙箱入账（escrow 托管 / deposit 押金）。
 */
public interface DemandSandboxPaymentMapper
{
    /** 某任务的收款记录（托管/押金各一行，含金额、付款人、状态与支付宝交易号）。 */
    List<DemandSandboxPayment> selectListByDemandId(@Param("demandId") Long demandId);
}
