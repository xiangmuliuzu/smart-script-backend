package com.smartscript.platform.trade.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** 推广单测试直付通道：不依赖沙箱配置，但复用付款前的归属/状态/锁坑校验。 */
class AlipaySandboxPromotionPaymentServiceTest {

    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    AlipaySandboxPaymentService sandbox = mock(AlipaySandboxPaymentService.class);
    AlipaySandboxPromotionPaymentService service;

    @BeforeEach
    void setup() {
        service = new AlipaySandboxPromotionPaymentService(jdbc, sandbox);
    }

    private void givenApply(long authorId, String status, String payStatus, Timestamp lockExpireAt) {
        Map<String, Object> row = Map.of(
                "apply_id", 66L,
                "apply_no", "PR20261210142942808",
                "author_id", authorId,
                "amount", new BigDecimal("490.00"),
                "status", status,
                "pay_status", payStatus,
                "lock_expire_at", lockExpireAt);
        when(jdbc.queryForList(anyString(), eq(66L))).thenReturn(List.of(row));
    }

    @Test
    void directPayMarksApplyPaidWithoutTouchingSandbox() {
        givenApply(2L, "approved", "unpaid",
                new Timestamp(System.currentTimeMillis() + TimeUnit.HOURS.toMillis(24)));
        when(jdbc.update(contains("UPDATE sys_promotion_application"), eq(66L))).thenReturn(1);

        Map<String, Object> result = service.directPay(66L, 2L);

        assertTrue(Boolean.TRUE.equals(result.get("paid")));
        assertTrue(Boolean.TRUE.equals(result.get("direct")));
        verify(jdbc).update(contains("status='paid',pay_status='paid'"), eq(66L));
        verify(jdbc).update(contains("sandbox_alipay_promotion_payment"), eq(66L));
        verify(sandbox, never()).requireSandbox();
    }

    @Test
    void directPayRejectsApplyOfAnotherAuthor() {
        givenApply(3L, "approved", "unpaid",
                new Timestamp(System.currentTimeMillis() + TimeUnit.HOURS.toMillis(24)));

        assertThrows(IllegalArgumentException.class, () -> service.directPay(66L, 2L));
        verify(jdbc, never()).update(contains("UPDATE sys_promotion_application"), eq(66L));
    }

    @Test
    void directPayRejectsExpiredSlotLock() {
        givenApply(2L, "approved", "unpaid",
                new Timestamp(System.currentTimeMillis() - TimeUnit.HOURS.toMillis(1)));

        IllegalStateException error =
                assertThrows(IllegalStateException.class, () -> service.directPay(66L, 2L));
        assertEquals("锁坑已失效，请重新提交推广申请", error.getMessage());
    }

    @Test
    void directPayRejectsNonPayableStatus() {
        givenApply(2L, "approved", "paid",
                new Timestamp(System.currentTimeMillis() + TimeUnit.HOURS.toMillis(24)));

        IllegalStateException error =
                assertThrows(IllegalStateException.class, () -> service.directPay(66L, 2L));
        assertEquals("当前推广申请状态不可付款", error.getMessage());
    }

    @Test
    void directPayReportsConflictWhenApplyChangedUnderneath() {
        givenApply(2L, "approved", "unpaid",
                new Timestamp(System.currentTimeMillis() + TimeUnit.HOURS.toMillis(24)));
        when(jdbc.update(contains("UPDATE sys_promotion_application"), eq(66L))).thenReturn(0);

        IllegalStateException error =
                assertThrows(IllegalStateException.class, () -> service.directPay(66L, 2L));
        assertEquals("推广单状态已变化，请刷新后重试", error.getMessage());
    }
}
