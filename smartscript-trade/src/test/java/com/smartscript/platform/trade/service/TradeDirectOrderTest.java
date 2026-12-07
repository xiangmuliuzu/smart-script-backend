package com.smartscript.platform.trade.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import com.smartscript.platform.trade.domain.SysOrder;
import com.smartscript.platform.trade.domain.SysWork;
import com.smartscript.platform.trade.mapper.SysOrderMapper;
import com.smartscript.platform.trade.mapper.SysOrderStatusLogMapper;
import com.smartscript.platform.trade.mapper.SysWorkCopyrightMapper;
import com.smartscript.platform.trade.mapper.SysWorkMapper;

/**
 * 按标价直购（订单 order_type=direct）服务层单元测试。
 *
 * 覆盖：三档取价、历史单价位回落、越权/不可交易拦截、幂等复用、
 * 版权分流（confirmed+合同 / paying 免合同）与卖方通知。
 */
class TradeDirectOrderTest
{
    private static final long WORK_ID = 42L;
    private static final long BUYER_ID = 106L;
    private static final long SELLER_ID = 1L;

    private SysOrderMapper orderMapper;
    private SysWorkMapper workMapper;
    private SysWorkCopyrightMapper copyrightMapper;
    private TradeContractService contractService;
    private TradeNotifyService notifyService;
    private JdbcTemplate jdbc;
    private TradeOrderService orderService;

    @BeforeEach
    void setUp()
    {
        orderMapper = mock(SysOrderMapper.class);
        workMapper = mock(SysWorkMapper.class);
        copyrightMapper = mock(SysWorkCopyrightMapper.class);
        contractService = mock(TradeContractService.class);
        notifyService = mock(TradeNotifyService.class);
        jdbc = mock(JdbcTemplate.class);

        orderService = new TradeOrderService();
        ReflectionTestUtils.setField(orderService, "orderMapper", orderMapper);
        ReflectionTestUtils.setField(orderService, "logMapper", mock(SysOrderStatusLogMapper.class));
        ReflectionTestUtils.setField(orderService, "workMapper", workMapper);
        ReflectionTestUtils.setField(orderService, "copyrightMapper", copyrightMapper);
        ReflectionTestUtils.setField(orderService, "contractService", contractService);
        ReflectionTestUtils.setField(orderService, "notifyService", notifyService);
        ReflectionTestUtils.setField(orderService, "jdbc", jdbc);
    }

    private SysWork tieredWork()
    {
        SysWork w = new SysWork();
        w.setWorkId(WORK_ID);
        w.setAuthorId(SELLER_ID);
        w.setTitle("测试作品");
        w.setAuthorName("作者甲");
        w.setTradeEnabled(1);
        w.setIsFree(0);
        w.setPrice(new BigDecimal("8000.00"));
        w.setPriceNonExclusive(new BigDecimal("3000.00"));
        w.setPriceExclusive(new BigDecimal("12000.00"));
        w.setPriceAdaptation(new BigDecimal("6000.00"));
        return w;
    }

    @Test
    @DisplayName("无版权直售：忽略授权类型入参，按单一标价成单且不落授权类型，免合同直达 paying")
    void noCopyrightIgnoresLicenseAndUsesSinglePrice()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(tieredWork());
        when(copyrightMapper.hasCertificatedCopyright(WORK_ID)).thenReturn(false);

        SysOrder order = orderService.createDirectOrder(WORK_ID, "exclusive", BUYER_ID);

        assertEquals("direct", order.getOrderType());
        assertNull(order.getLicenseType());
        assertEquals(new BigDecimal("8000.00"), order.getTotalAmount());
        assertEquals(TradeOrderService.ORDER_STATUS_PAYING, order.getStatus());
        assertEquals(order.getTotalAmount(), order.getSellerAmount());
        verify(orderMapper).insertOrder(order);
        verify(contractService, never()).autoGenerateContract(any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(notifyService).notifyDirectOrderCreated(any(), anyString(), anyString(), any(), any(), eq(SELLER_ID), eq(false));
    }

    @Test
    @DisplayName("有版权作品：confirmed + 自动生成合同（金额取所选档）")
    void copyrightedCreatesContract()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(tieredWork());
        when(copyrightMapper.hasCertificatedCopyright(WORK_ID)).thenReturn(true);

        SysOrder order = orderService.createDirectOrder(WORK_ID, "non_exclusive", BUYER_ID);

        assertEquals(TradeOrderService.ORDER_STATUS_CONFIRMED, order.getStatus());
        assertEquals(new BigDecimal("3000.00"), order.getTotalAmount());
        ArgumentCaptor<BigDecimal> amount = ArgumentCaptor.forClass(BigDecimal.class);
        verify(contractService).autoGenerateContract(any(), any(), eq(BUYER_ID), eq(SELLER_ID),
                any(), any(), any(), amount.capture(), eq("non_exclusive"));
        assertEquals(new BigDecimal("3000.00"), amount.getValue());
    }

    @Test
    @DisplayName("有版权但历史作品未配三档：回落单一标价")
    void legacySinglePriceFallback()
    {
        SysWork w = tieredWork();
        w.setPriceNonExclusive(null);
        w.setPriceExclusive(null);
        w.setPriceAdaptation(null);
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(w);
        when(copyrightMapper.hasCertificatedCopyright(WORK_ID)).thenReturn(true);

        SysOrder order = orderService.createDirectOrder(WORK_ID, "adaptation", BUYER_ID);

        assertEquals(new BigDecimal("8000.00"), order.getTotalAmount());
    }

    @Test
    @DisplayName("购买自己的作品被拒")
    void ownWorkRejected()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(tieredWork());
        assertThrows(IllegalArgumentException.class,
                () -> orderService.createDirectOrder(WORK_ID, "exclusive", SELLER_ID));
        verify(orderMapper, never()).insertOrder(any());
    }

    @Test
    @DisplayName("有版权作品非法授权类型被拒；无版权作品不校验授权类型")
    void badLicenseTypeRejected()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(tieredWork());
        when(copyrightMapper.hasCertificatedCopyright(WORK_ID)).thenReturn(true);
        assertThrows(IllegalArgumentException.class,
                () -> orderService.createDirectOrder(WORK_ID, "broadcast", BUYER_ID));

        when(copyrightMapper.hasCertificatedCopyright(WORK_ID)).thenReturn(false);
        SysOrder order = orderService.createDirectOrder(WORK_ID, "broadcast", BUYER_ID);
        assertEquals(new BigDecimal("8000.00"), order.getTotalAmount());
    }

    @Test
    @DisplayName("未开启交易/免费作品被拒")
    void notTradeableRejected()
    {
        SysWork off = tieredWork();
        off.setTradeEnabled(0);
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(off);
        assertThrows(IllegalArgumentException.class,
                () -> orderService.createDirectOrder(WORK_ID, "exclusive", BUYER_ID));

        SysWork free = tieredWork();
        free.setTradeEnabled(1);
        free.setIsFree(1);
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(free);
        assertThrows(IllegalArgumentException.class,
                () -> orderService.createDirectOrder(WORK_ID, "exclusive", BUYER_ID));
    }

    @Test
    @DisplayName("无任何标价（三档与单价皆空）被拒")
    void noPriceRejected()
    {
        SysWork w = tieredWork();
        w.setPriceExclusive(null);
        w.setPrice(null);
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(w);
        assertThrows(IllegalArgumentException.class,
                () -> orderService.createDirectOrder(WORK_ID, "exclusive", BUYER_ID));
    }

    @Test
    @DisplayName("同买家同作品同档已有在售直购单：幂等复用不重复建单")
    void idempotentReuse()
    {
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(tieredWork());
        when(copyrightMapper.hasCertificatedCopyright(WORK_ID)).thenReturn(true);
        SysOrder existing = new SysOrder();
        existing.setOrderId(999L);
        existing.setStatus(TradeOrderService.ORDER_STATUS_PAYING);
        when(jdbc.queryForList(anyString(), eq(Long.class), any(), any(), any()))
                .thenReturn(List.of(999L));
        when(orderMapper.selectOrderById(999L)).thenReturn(existing);

        SysOrder order = orderService.createDirectOrder(WORK_ID, "exclusive", BUYER_ID);

        assertNotNull(order);
        assertEquals(999L, order.getOrderId());
        verify(orderMapper, never()).insertOrder(any());
    }
}
