package com.smartscript.platform.trade.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.ruoyi.framework.realtime.RealtimePushService;
import com.smartscript.platform.trade.service.TradeContractService;
import com.smartscript.platform.user.security.AppIdentityContext;

/**
 * 合同内容版本化（content_version）与并发控制单测：
 * if-match 拒绝、成功路径 bump、修订留痕、买卖双方事件帧。
 */
class TradeContractVersionTest
{
    private JdbcTemplate jdbc;
    private RealtimePushService realtimePush;
    private TradeContractService service;

    @BeforeEach
    void setUp()
    {
        jdbc = mock(JdbcTemplate.class);
        realtimePush = mock(RealtimePushService.class);
        service = new TradeContractService();
        ReflectionTestUtils.setField(service, "jdbc", jdbc);
        ReflectionTestUtils.setField(service, "realtimePush", realtimePush);
        SecurityContextHolder.getContext().setAuthentication(
                new AppIdentityContext(1L, "user", "0", null, "测试买方", null, "APPROVED", 1L, "jti", null));

        when(jdbc.queryForMap(contains("sys_contract c JOIN"), org.mockito.ArgumentMatchers.any(Object[].class)))
                .thenReturn(detailRow());
        when(jdbc.queryForMap(contains("FOR UPDATE"), org.mockito.ArgumentMatchers.any(Object[].class)))
                .thenReturn(lockRow(3));
        when(jdbc.update(anyString(), org.mockito.ArgumentMatchers.any(Object[].class))).thenReturn(1);
    }

    @AfterEach
    void tearDown()
    {
        SecurityContextHolder.clearContext();
    }

    private static Map<String, Object> lockRow(int contentVersion)
    {
        Map<String, Object> m = new HashMap<>();
        m.put("buyerId", 1L);
        m.put("sellerId", 2L);
        m.put("orderId", 9L);
        m.put("status", "pending");
        m.put("sourceType", "template");
        m.put("buyerSignStatus", 0);
        m.put("sellerSignStatus", 0);
        m.put("contentVersion", contentVersion);
        return m;
    }

    private static Map<String, Object> detailRow()
    {
        Map<String, Object> m = new HashMap<>();
        m.put("contractId", 100L);
        m.put("contractNo", "CT20261202001");
        m.put("orderNo", "OD20261202001");
        m.put("workTitle", "测试作品");
        m.put("buyerName", "买方");
        m.put("sellerName", "卖方");
        m.put("amount", new BigDecimal("100.00"));
        m.put("status", "pending");
        m.put("contentVersion", 3);
        m.put("sourceType", "template");
        return m;
    }

    @Test
    @DisplayName("条款编辑：expectedVersion 落后即拒绝，不触库不推帧")
    void editRejectsStaleVersion()
    {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> service.updateContractContent(100L, "TPL_COPYRIGHT_TRANSFER", "第一条 新条款", 2));
        assertTrue(e.getMessage().contains("新版本"), e.getMessage());
        verify(jdbc, never()).update(contains("UPDATE sys_contract"), org.mockito.ArgumentMatchers.any(Object[].class));
        verify(realtimePush, never()).pushContractEventAfterCommit(anyString(), eq(100L), eq(9L),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), anyCollection());
    }

    @Test
    @DisplayName("条款编辑：版本一致成功 bump、写修订、提交后向双方推 content_updated")
    void editBumpsVersionAndNotifies()
    {
        Map<String, Object> result = service.updateContractContent(100L, "TPL_COPYRIGHT_TRANSFER", "第一条 新条款", 3);
        assertEquals(100L, result.get("contractId"));

        ArgumentCaptor<String> sqls = ArgumentCaptor.forClass(String.class);
        verify(jdbc, atLeastOnce()).update(sqls.capture(), org.mockito.ArgumentMatchers.any(Object[].class));
        List<String> captured = sqls.getAllValues();
        assertTrue(captured.stream().anyMatch(s -> s.contains("UPDATE sys_contract")
                        && s.contains("content_version = content_version + 1")
                        && s.contains("AND content_version = ?")),
                "CAS 更新应带版本 bump 与 if-match 条件");
        assertTrue(captured.stream().anyMatch(s -> s.contains("INSERT INTO sys_contract_revision")),
                "应写入修订快照");
        verify(realtimePush).pushContractEventAfterCommit(eq("content_updated"), eq(100L), eq(9L), eq(4),
                eq(1L), eq(List.of(1L, 2L)));
    }

    @Test
    @DisplayName("切回模板：不带 expectedVersion 时仍可成功（兼容旧客户端），版本照常 bump")
    void switchTemplateWithoutVersionStillBumps()
    {
        service.switchToTemplate(100L, "TPL_COPYRIGHT_LICENSE", null);
        ArgumentCaptor<String> sqls = ArgumentCaptor.forClass(String.class);
        verify(jdbc, atLeastOnce()).update(sqls.capture(), org.mockito.ArgumentMatchers.any(Object[].class));
        assertTrue(sqls.getAllValues().stream().anyMatch(s -> s.contains("UPDATE sys_contract")
                        && s.contains("content_version = content_version + 1")),
                "切回模板也应 bump 版本");
        verify(realtimePush).pushContractEventAfterCommit(eq("content_updated"), eq(100L), eq(9L), eq(4),
                eq(1L), eq(new ArrayList<>(List.of(1L, 2L))));
    }

    @Test
    @DisplayName("修订记录：非当事人查看被拒绝")
    void revisionsRequireParty()
    {
        Map<String, Object> other = lockRow(0);
        other.put("buyerId", 8L);
        other.put("sellerId", 9L);
        when(jdbc.queryForMap(contains("SELECT buyer_id AS buyerId, seller_id AS sellerId FROM sys_contract"),
                org.mockito.ArgumentMatchers.any(Object[].class))).thenReturn(other);
        assertThrows(IllegalStateException.class, () -> service.listRevisions(100L));
    }
}
