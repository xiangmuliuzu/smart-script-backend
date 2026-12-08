package com.smartscript.platform.content.util;

import java.math.BigDecimal;
import java.util.List;
import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.domain.WorkLicensePrice;

/**
 * 上架前的定价校验：读者能在书城看到的作品，必须先具备可成交的标价。
 *
 * <p>按版权登记状态分流（与立即购买取价口径一致）：</p>
 * <ul>
 *   <li>未登记版权：只能按单一标价直售，{@code sys_work.price} 必须已设置且大于 0；</li>
 *   <li>已登记版权：按合作方式售卖，至少要配置一种合作方式，且每个已配置档位的标价都大于 0。</li>
 * </ul>
 *
 * <p>版权口径取 {@code copyright_registration_status}（证书 issued 或申请 certificated），
 * 由 {@code SysContentWorkMapper.selectWorkVo} 下发；调用方须传入带该列的作品与档位
 * （档位优先取 sys_work_license_price，旧数据回落 sys_work 三列）。</p>
 *
 * <p>只在「置为 on_shelf」时调用，下架不设前置。</p>
 */
public final class WorkShelfPricingGuard
{
    /** 内容模块的版权登记口径：已登记发证。 */
    public static final String REGISTERED = "registered";

    private WorkShelfPricingGuard()
    {
    }

    /**
     * 校验作品是否满足上架定价条件。
     *
     * @param work  带 copyrightRegistrationStatus 与 price 的作品
     * @param tiers 已登记版权作品需校验的合作方式档位（未登记可传 null）
     * @throws IllegalArgumentException 定价不完整，禁止上架
     */
    public static void requirePublishable(SysWork work, List<WorkLicensePrice> tiers)
    {
        if (work == null)
        {
            throw new IllegalArgumentException("作品不存在，不能上架");
        }
        if (REGISTERED.equals(work.getCopyrightRegistrationStatus()))
        {
            requireTierPricing(tiers);
            return;
        }
        requirePositive(work.getPrice(), "该作品尚未登记版权，上架前请先设置标价");
    }

    private static void requireTierPricing(List<WorkLicensePrice> tiers)
    {
        if (tiers == null || tiers.isEmpty())
        {
            throw new IllegalArgumentException("该作品已登记版权，上架前请至少设置一种合作方式及其标价");
        }
        for (WorkLicensePrice tier : tiers)
        {
            if (tier == null)
            {
                continue;
            }
            String name = tier.getLicenseName() == null || tier.getLicenseName().isBlank()
                    ? tier.getLicenseKey() : tier.getLicenseName();
            requirePositive(tier.getPrice(), "已登记版权的作品上架前须设置「" + name + "」的标价");
        }
    }

    private static void requirePositive(BigDecimal price, String message)
    {
        if (price == null || price.signum() <= 0)
        {
            throw new IllegalArgumentException(message);
        }
    }
}
