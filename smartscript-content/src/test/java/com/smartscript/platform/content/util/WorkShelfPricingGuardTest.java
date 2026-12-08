package com.smartscript.platform.content.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.domain.WorkLicensePrice;

/** 上架定价前置校验：未确权要单一标价，已确权要把已配置合作方式的标价填齐。 */
class WorkShelfPricingGuardTest
{
    private static SysWork workOf(String copyrightStatus)
    {
        SysWork work = new SysWork();
        work.setWorkId(1001L);
        work.setCopyrightRegistrationStatus(copyrightStatus);
        return work;
    }

    private static List<WorkLicensePrice> tiersOf(Object... keyPrice)
    {
        java.util.List<WorkLicensePrice> tiers = new java.util.ArrayList<>();
        for (int i = 0; i < keyPrice.length; i += 2)
        {
            tiers.add(new WorkLicensePrice((String) keyPrice[i], "授权" + keyPrice[i],
                    (BigDecimal) keyPrice[i + 1], i / 2 + 1));
        }
        return tiers;
    }

    @Test
    @DisplayName("未登记版权：标价大于 0 才放行")
    void unregisteredRequiresBasePrice()
    {
        SysWork work = workOf("unregistered");
        assertThrows(IllegalArgumentException.class, () -> WorkShelfPricingGuard.requirePublishable(work, null));
        work.setPrice(BigDecimal.ZERO);
        assertThrows(IllegalArgumentException.class, () -> WorkShelfPricingGuard.requirePublishable(work, null));
        work.setPrice(new BigDecimal("199.00"));
        WorkShelfPricingGuard.requirePublishable(work, null);
    }

    @Test
    @DisplayName("版权口径缺失按未登记处理（只认 registered）")
    void missingCopyrightColumnTreatedAsUnregistered()
    {
        SysWork work = workOf(null);
        work.setPrice(new BigDecimal("199"));
        WorkShelfPricingGuard.requirePublishable(work,
                tiersOf("exclusive", new BigDecimal("899")));
    }

    @Test
    @DisplayName("已登记版权：至少要有一种合作方式")
    void registeredRequiresAtLeastOneTier()
    {
        SysWork work = workOf("registered");
        work.setPrice(new BigDecimal("199"));
        IllegalArgumentException empty = assertThrows(IllegalArgumentException.class,
                () -> WorkShelfPricingGuard.requirePublishable(work, List.of()));
        assertEquals("该作品已登记版权，上架前请至少设置一种合作方式及其标价", empty.getMessage());
        assertThrows(IllegalArgumentException.class, () -> WorkShelfPricingGuard.requirePublishable(work, null));
    }

    @Test
    @DisplayName("已登记版权：每个已配置档位标价都必须大于 0")
    void registeredRequiresEveryTierPriced()
    {
        SysWork work = workOf("registered");
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> WorkShelfPricingGuard.requirePublishable(work,
                        tiersOf("non_exclusive", new BigDecimal("499"), "adaptation", BigDecimal.ZERO)));
        assertEquals("已登记版权的作品上架前须设置「授权adaptation」的标价", missing.getMessage());

        WorkShelfPricingGuard.requirePublishable(work,
                tiersOf("non_exclusive", new BigDecimal("499"), "adaptation", new BigDecimal("1599")));
    }

    @Test
    @DisplayName("档位缺名称时用标识兜底，避免文案出现空引号")
    void tierWithoutNameFallsBackToKey()
    {
        WorkLicensePrice anonymous = new WorkLicensePrice("c_promo", "", new BigDecimal("0"), 1);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> WorkShelfPricingGuard.requirePublishable(workOf("registered"), List.of(anonymous)));
        assertEquals("已登记版权的作品上架前须设置「c_promo」的标价", error.getMessage());
    }

    @Test
    @DisplayName("作品不存在 → 拒绝上架")
    void missingWorkRejected()
    {
        assertThrows(IllegalArgumentException.class,
                () -> WorkShelfPricingGuard.requirePublishable(null, null));
    }
}
