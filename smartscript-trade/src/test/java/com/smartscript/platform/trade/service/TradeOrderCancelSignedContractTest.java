package com.smartscript.platform.trade.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import com.smartscript.platform.trade.domain.SysOrder;
import com.smartscript.platform.trade.mapper.SysOrderMapper;
import com.smartscript.platform.trade.mapper.SysOrderStatusLogMapper;

/**
 * 取消订单签满锁定：合同双方已签满后任何一方均不可直接取消；免签待付款单仍可由买方取消；卖方永不可取消。
 */
class TradeOrderCancelSignedContractTest
{
    private static final long ORDER_ID = 77L;
    private static final long BUYER_ID = 106L;
    private static final long SELLER_ID = 1L;

    private SysOrderMapper orderMapper;
    private JdbcTemplate jdbc;
    private TradeOrderService orderService;

    @BeforeEach
    void setUp()
    {
        orderMapper = mock(SysOrderMapper.class);
        jdbc = mock(JdbcTemplate.class);

        orderService = new TradeOrderService();
        ReflectionTestUtils.setField(orderService, "orderMapper", orderMapper);
        ReflectionTestUtils.setField(orderService, "logMapper", mock(SysOrderStatusLogMapper.class));
        ReflectionTestUtils.setField(orderService, "jdbc", jdbc);
        ReflectionTestUtils.setField(orderService, "notifyService", mock(TradeNotifyService.class));
        ReflectionTestUtils.setField(orderService, "realtimePush",
                mock(com.ruoyi.framework.realtime.RealtimePushService.class));
    }

    private SysOrder payingOrder()
    {
        SysOrder order = new SysOrder();
        order.setOrderId(ORDER_ID);
        order.setOrderNo("ORD-77");
        order.setStatus(TradeOrderService.ORDER_STATUS_PAYING);
        order.setBuyerId(BUYER_ID);
        order.setSellerId(SELLER_ID);
        order.setBuyerName("买方");
        order.setSellerName("卖方");
        return order;
    }

    private void stubSignedContractCount(int count)
    {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(count);
    }

    @Test
    @DisplayName("双方已签满后买方取消被拒")
    void buyerCannotCancelAfterBothSigned()
    {
        when(orderMapper.selectOrderById(ORDER_ID)).thenReturn(payingOrder());
        stubSignedContractCount(1);

        RuntimeException e = assertThrows(RuntimeException.class,
                () -> orderService.cancelOrder(ORDER_ID, BUYER_ID, "不想买了"));
        assertTrue(e.getMessage().contains("合同双方已签署完成"), e.getMessage());
    }

    @Test
    @DisplayName("免签待付款单买方仍可取消")
    void buyerCanCancelUnsignedPayingOrder()
    {
        when(orderMapper.selectOrderById(ORDER_ID)).thenReturn(payingOrder());
        stubSignedContractCount(0);
        when(jdbc.update(anyString(), any(), any(), any(), any())).thenReturn(1);
        when(jdbc.queryForList(anyString(), eq(Long.class), any())).thenReturn(List.of());

        assertDoesNotThrow(() -> orderService.cancelOrder(ORDER_ID, BUYER_ID, "取消原因"));
    }

    @Test
    @DisplayName("卖方永不可取消（签满与否均然）")
    void sellerCanNeverCancel()
    {
        when(orderMapper.selectOrderById(ORDER_ID)).thenReturn(payingOrder());
        stubSignedContractCount(0);

        RuntimeException e = assertThrows(RuntimeException.class,
                () -> orderService.cancelOrder(ORDER_ID, SELLER_ID, null));
        assertTrue(e.getMessage().contains("只有买方"), e.getMessage());
    }
}
