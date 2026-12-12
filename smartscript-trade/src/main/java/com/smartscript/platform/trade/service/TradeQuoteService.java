package com.smartscript.platform.trade.service;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.uuid.Seq;
import com.smartscript.platform.trade.domain.SysInquiry;
import com.smartscript.platform.trade.domain.SysOrder;
import com.smartscript.platform.trade.domain.SysQuote;
import com.smartscript.platform.trade.domain.SysWork;
import com.smartscript.platform.trade.mapper.SysInquiryMapper;
import com.smartscript.platform.trade.mapper.SysQuoteMapper;
import com.smartscript.platform.trade.mapper.SysWorkCopyrightMapper;
import com.smartscript.platform.trade.mapper.SysWorkMapper;

/**
 * C module: quote/negotiation service.
 *
 * 报价状态枚举（2026-09-29 甲方双端拆分后定稿）：
 *   pending（待买方确认，卖方报价产生）/ pending_seller（待卖方确认，买方议价产生）
 *   / accepted（已接受）/ rejected（已拒绝）/ expired（已过期）。
 * 状态机：仅 pending（待买方确认）可在甲方 PC 端被接受/拒绝；接受即生成订单（幂等，委托 TradeOrderService）。
 * pending_seller（买方议价）需卖方在客户端确认，本端不可接受/拒绝，仅可修改金额。
 * 过期报价（expireAt 早于当前时间）不可接受。
 *
 * 议价区间约束（2026-09-30 用户决策）：所有作品均可议价，区间与授权类型无关；
 * 作品一旦设置 negotiable_min/negotiable_max，则卖方报价、买方议价、修改报价
 * 三者的金额都必须落在区间内（只填单边则只约束该边），两边留空表示不限。
 */
@Service
public class TradeQuoteService
{
    /** 待买方确认：卖方报价（quoter_role=seller）落此状态，甲方 PC 端可接受/拒绝 */
    public static final String QUOTE_PENDING = "pending";
    /** 待卖方确认：买方议价（quoter_role=buyer）落此状态，须由卖方在客户端确认 */
    public static final String QUOTE_PENDING_SELLER = "pending_seller";
    public static final String QUOTE_ACCEPTED = "accepted";
    public static final String QUOTE_REJECTED = "rejected";
    public static final String QUOTE_EXPIRED = "expired";

    /* 报价方角色（sys_quote.quoter_role）：卖方报价 / 买方议价 */
    public static final String QUOTER_ROLE_SELLER = "seller";
    public static final String QUOTER_ROLE_BUYER = "buyer";

    /* 操作端角色（2026-09-29 甲方双端拆分）：甲方 PC 端为买方视角，客户端为卖方视角。
       报价只能由报价方本人修改：买方不可改卖方报价，卖方不可改买方议价。 */
    public static final String OPERATOR_ROLE_BUYER = QUOTER_ROLE_BUYER;
    public static final String OPERATOR_ROLE_SELLER = QUOTER_ROLE_SELLER;

    /** 报价默认有效天数（DDL valid_days NOT NULL），PRD 未细化，C 出方案：7 天 */
    private static final int DEFAULT_QUOTE_VALID_DAYS = 7;

    @Autowired
    private SysQuoteMapper quoteMapper;

    @Autowired
    private SysInquiryMapper inquiryMapper;

    @Autowired
    private SysWorkMapper workMapper;

    /** 版权分流唯一判定入口：作品是否存在已确权版权记录（与建单口径一致）。 */
    @Autowired
    private SysWorkCopyrightMapper copyrightMapper;

    @Autowired
    private TradeOrderService orderService;

    /** 交易全生命周期站内通知统一出口。 */
    @Autowired
    private TradeNotifyService notifyService;

    public List<SysQuote> selectQuoteList(SysQuote quote)
    {
        return quoteMapper.selectQuoteList(quote);
    }

    public SysQuote selectQuoteById(Long quoteId)
    {
        return quoteMapper.selectQuoteById(quoteId);
    }

    public int insertQuote(SysQuote quote)
    {
        return quoteMapper.insertQuote(quote);
    }

    /**
     * 提交报价（分工条目 17，PRD APP-TRADE-03）：卖方对询盘报价，quoter_role=seller。
     */
    @Transactional
    public SysQuote createQuote(SysQuote quote)
    {
        return submitQuote(quote, QUOTER_ROLE_SELLER);
    }

    /**
     * 买方议价（分工条目 19，PRD「报价变更保留记录」）：
     * 以新增一行 quoter_role=buyer 的报价保留历史，不改写卖方原报价行。
     */
    @Transactional
    public SysQuote counterOffer(SysQuote quote)
    {
        return submitQuote(quote, QUOTER_ROLE_BUYER);
    }

    /**
     * 报价/议价入库公用逻辑：校验询盘可报价 → 补齐 NOT NULL 字段（DDL 约束）
     * → 生成 quote_no/expire_at → insert → 询盘置 quoted。
     */
    private SysQuote submitQuote(SysQuote quote, String forcedRole)
    {
        if (quote.getInquiryId() == null)
        {
            throw new RuntimeException("关联询盘ID不能为空");
        }
        validatePrice(quote.getPrice());
        // 报价写入前锁住询盘，避免已成交或已关闭的询盘收到新报价。
        inquiryMapper.lockInquiry(quote.getInquiryId());
        SysInquiry inquiry = inquiryMapper.selectInquiryById(quote.getInquiryId());
        if (inquiry == null)
        {
            throw new RuntimeException("关联询盘不存在: " + quote.getInquiryId());
        }
        if (TradeInquiryService.INQUIRY_STATUS_DEAL.equals(inquiry.getStatus())
                || TradeInquiryService.INQUIRY_STATUS_CLOSED.equals(inquiry.getStatus()))
        {
            throw new RuntimeException("询盘已达成或已关闭，不可报价: " + inquiry.getStatus());
        }
        // 2026-09-29 收紧：已被拒绝的询盘不可再报价
        if (TradeInquiryService.INQUIRY_STATUS_REJECTED.equals(inquiry.getStatus()))
        {
            throw new RuntimeException("询盘已被拒绝，不可报价");
        }
        // P1-08：报价入口过期校验——询盘 expire_at 已过则不可再报价（Quartz 任务关闭前的兼容校验）
        if (inquiry.getExpireAt() != null && inquiry.getExpireAt().before(new Date()))
        {
            throw new RuntimeException("询盘已过期，不可报价");
        }
        // 议价区间守卫：卖方报价与买方议价同样受作品 negotiable_min/max 约束
        assertPriceWithinNegotiableRange(inquiry.getWorkId(), quote.getPrice(),
                QUOTER_ROLE_BUYER.equals(forcedRole) ? "议价" : "报价");

        quote.setQuoterRole(forcedRole);
        quote.setSellerId(inquiry.getSellerId());
        if (quote.getQuoterId() == null)
        {
            quote.setQuoterId(QUOTER_ROLE_BUYER.equals(forcedRole)
                    ? inquiry.getBuyerId() : inquiry.getSellerId());
        }
        if (quote.getLicenseType() == null || quote.getLicenseType().isEmpty())
        {
            quote.setLicenseType(inquiry.getLicenseType());
        }
        if (quote.getValidDays() == null || quote.getValidDays() <= 0)
        {
            quote.setValidDays(DEFAULT_QUOTE_VALID_DAYS);
        }
        quote.setQuoteNo("QT" + Seq.getId());
        // 卖方报价 → 待买方确认（本端可接受/拒绝）；买方议价 → 待卖方确认（本端不可接受/拒绝）
        quote.setStatus(QUOTER_ROLE_BUYER.equals(forcedRole) ? QUOTE_PENDING_SELLER : QUOTE_PENDING);
        quote.setExpireAt(daysFromNow(quote.getValidDays()));
        // APP 端 Controller 已设置 createBy（userId），此处仅在未设置时回退到管理端 getUsername
        if (quote.getCreateBy() == null || quote.getCreateBy().isEmpty())
        {
            quote.setCreateBy(safeGetOperatorName());
        }
        quote.setCreateTime(new Date());
        quoteMapper.insertQuote(quote);

        // 提交报价后询盘进入 quoted（PRD APP-CREATOR-03 待回复→已报价）
        if (TradeInquiryService.INQUIRY_STATUS_PENDING.equals(inquiry.getStatus()))
        {
            int changed = inquiryMapper.updateStatusCas(inquiry.getInquiryId(),
                    TradeInquiryService.INQUIRY_STATUS_QUOTED,
                    List.of(TradeInquiryService.INQUIRY_STATUS_PENDING), quote.getCreateBy());
            if (changed != 1) throw new ServiceException("询盘状态已变化，请刷新后重试", 409);
        }
        notifyService.notifyQuoteSubmitted(quote, inquiry);
        return quote;
    }

    /**
     * 修改报价（分工条目 18）：待确认状态（pending / pending_seller）可改
     * （accepted/rejected/expired 不可），且**仅报价方本人可改**：
     * 买方端不可修改卖方报价，卖方端不可修改买方议价。改动经 @Log 留痕。
     */
    @Transactional
    public int modifyQuote(Long quoteId, SysQuote patch)
    {
        return modifyQuote(quoteId, patch, OPERATOR_ROLE_BUYER);
    }

    /**
     * 修改报价（显式指定操作端角色，供客户端/APP 端复用）。
     * @param operatorRole 操作端角色：{@link #OPERATOR_ROLE_BUYER}（甲方 PC）/ {@link #OPERATOR_ROLE_SELLER}（客户端）
     */
    @Transactional
    public int modifyQuote(Long quoteId, SysQuote patch, String operatorRole)
    {
        SysQuote quote = quoteMapper.selectQuoteForUpdate(quoteId);
        if (quote == null)
        {
            throw new RuntimeException("报价不存在: " + quoteId);
        }
        if (!QUOTE_PENDING.equals(quote.getStatus()) && !QUOTE_PENDING_SELLER.equals(quote.getStatus()))
        {
            throw new RuntimeException("仅待确认报价可修改，当前状态: " + quote.getStatus());
        }
        assertQuoteOwner(quote, operatorRole, "修改");
        inquiryMapper.lockInquiry(quote.getInquiryId());
        SysInquiry inquiry = inquiryMapper.selectInquiryById(quote.getInquiryId());
        if (inquiry == null)
        {
            throw new RuntimeException("报价关联的询盘不存在: " + quote.getInquiryId());
        }
        assertInquiryNegotiable(inquiry, "修改报价");
        // 改价同样受作品议价区间约束（2026-09-30 决策：双方所有出价都须在区间内）
        if (patch.getPrice() != null)
        {
            validatePrice(patch.getPrice());
            assertPriceWithinNegotiableRange(inquiry.getWorkId(), patch.getPrice(), "修改报价");
        }
        SysQuote update = new SysQuote();
        update.setQuoteId(quoteId);
        update.setPrice(patch.getPrice());
        update.setLicenseType(patch.getLicenseType());
        update.setDescription(patch.getDescription());
        Integer validDays = patch.getValidDays();
        update.setValidDays(validDays);
        if (validDays != null && validDays > 0)
        {
            update.setExpireAt(daysFromNow(validDays));
        }
        update.setUpdateBy(safeGetOperatorName());
        update.setUpdateTime(new Date());
        int changed = quoteMapper.updateQuote(update);
        if (changed != 1) throw new ServiceException("报价状态已变化，请刷新后重试", 409);
        if (patch.getPrice() != null)
        {
            quote.setPrice(patch.getPrice());
        }
        if (patch.getDescription() != null)
        {
            quote.setDescription(patch.getDescription());
        }
        notifyService.notifyQuoteModified(quote, inquiry, safeGetOperatorName(), System.currentTimeMillis());
        return changed;
    }

    // sys_quote.price 与订单金额均以元存储，最多两位小数。
    static void validatePrice(BigDecimal price)
    {
        if (price == null || price.signum() <= 0 || price.compareTo(new BigDecimal("9999999999.99")) > 0
                || price.stripTrailingZeros().scale() > 2)
        {
            throw new ServiceException("报价须大于零且不超过 9999999999.99 元，最多两位小数", 400);
        }
    }

    /** 当前时间 + days 天 */
    private Date daysFromNow(int days)
    {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.add(java.util.Calendar.DAY_OF_MONTH, days);
        return c.getTime();
    }

    /**
     * 报价归属校验：报价只能由报价方本人操作。
     * 卖方报价（seller）只能由卖方端修改；买方议价（buyer）只能由买方端修改。
     */
    private void assertQuoteOwner(SysQuote quote, String operatorRole, String action)
    {
        if (operatorRole == null || operatorRole.isEmpty())
        {
            return;
        }
        if (!operatorRole.equals(quote.getQuoterRole()))
        {
            String ownerSide = QUOTER_ROLE_SELLER.equals(quote.getQuoterRole()) ? "卖方" : "买方";
            String currentSide = OPERATOR_ROLE_SELLER.equals(operatorRole) ? "卖方端" : "买方端";
            throw new RuntimeException(ownerSide + "报价只能由" + ownerSide + "修改，当前为"
                    + currentSide + "，不可" + action + "（报价方: " + quote.getQuoterRole() + "）");
        }
    }

    /**
     * 接受报价（甲方 PC = 买方视角）：买方接受卖方报价（pending）→ 生成订单。
     */
    @Transactional(noRollbackFor = ExpiredQuoteException.class)
    public SysOrder acceptQuote(Long quoteId)
    {
        return acceptQuote(quoteId, OPERATOR_ROLE_BUYER);
    }

    /**
     * 接受报价（双向，2026-09-29 用户决策：直接成交或议价中任意一方接受都直接生成订单）。
     * 买方端接受卖方报价（pending）；卖方端（客户端）接受买方议价（pending_seller）。
     * 流程：确认权校验 + 过期校验 → 报价 CAS 置 accepted → 生成订单（幂等）→ 询盘置 deal。
     *
     * @param operatorRole 操作端角色：{@link #OPERATOR_ROLE_BUYER} / {@link #OPERATOR_ROLE_SELLER}
     */
    @Transactional(noRollbackFor = ExpiredQuoteException.class)
    public SysOrder acceptQuote(Long quoteId, String operatorRole)
    {
        return acceptQuote(quoteId, operatorRole, null);
    }

    @Transactional(noRollbackFor = ExpiredQuoteException.class)
    public SysOrder acceptQuote(Long quoteId, String operatorRole, BigDecimal expectedPrice)
    {
        SysQuote quote = quoteMapper.selectQuoteForUpdate(quoteId);
        if (quote == null)
        {
            throw new RuntimeException("报价不存在: " + quoteId);
        }
        assertCanConfirm(quote, operatorRole, "接受");
        validatePrice(quote.getPrice());
        // 旧客户端未带确认金额时，仅接受从未修改的原始报价。
        if (expectedPrice == null ? quote.getUpdateTime() != null : quote.getPrice().compareTo(expectedPrice) != 0)
        {
            throw new ServiceException("报价已变化，请刷新报价并重新确认金额", 409);
        }
        if (quote.getExpireAt() != null && quote.getExpireAt().before(new Date()))
        {
            // 过期报价不可接受，顺带纠正状态（CAS，并发已处理则静默跳过）
            quoteMapper.updateQuoteStatusCas(quoteId, QUOTE_EXPIRED, quote.getStatus(), safeGetOperatorName());
            throw new ExpiredQuoteException();
        }

        inquiryMapper.lockInquiry(quote.getInquiryId());
        SysInquiry inquiry = inquiryMapper.selectInquiryById(quote.getInquiryId());
        if (inquiry == null)
        {
            throw new RuntimeException("报价关联的询盘不存在: " + quote.getInquiryId());
        }
        assertInquiryNegotiable(inquiry, "接受报价");

        // 报价终态 CAS 写回：并发接受/拒绝只有一方生效；先翻转状态再生成订单，保证订单只建一次
        int acceptChanged = quoteMapper.updateQuoteStatusCas(quoteId, QUOTE_ACCEPTED,
                quote.getStatus(), safeGetOperatorName());
        if (acceptChanged != 1)
        {
            throw new RuntimeException("该报价已被处理，请刷新后重试");
        }

        SysOrder order = orderService.generateOrderFromInquiry(
                inquiry, quoteId, quote.getPrice(), "quote", "Quote accepted, order generated");

        // 询盘置 deal（CAS：仅 pending/quoted/accepted 可置 deal，并发抢先接受则 0 行 → 抛错回滚本次接受，问题5）
        // 注：上一步 generateOrderFromInquiry 与本报错同属一个事务，回滚会一并撤销刚建的订单，不会残留脏单
        int dealChanged = inquiryMapper.updateStatusCas(inquiry.getInquiryId(),
                TradeInquiryService.INQUIRY_STATUS_DEAL,
                java.util.Arrays.asList(TradeInquiryService.INQUIRY_STATUS_PENDING,
                        TradeInquiryService.INQUIRY_STATUS_QUOTED,
                        TradeInquiryService.INQUIRY_STATUS_ACCEPTED),
                safeGetOperatorName());
        if (dealChanged != 1)
        {
            throw new RuntimeException("询盘状态已变化（可能已被并发接受），请刷新后重试");
        }

        // 一方接受报价 → 通知另一方（未接受的那方）订单已生成、进入订单流程
        Long counterpartId = OPERATOR_ROLE_BUYER.equals(operatorRole) ? inquiry.getSellerId() : inquiry.getBuyerId();
        String acceptorName = OPERATOR_ROLE_BUYER.equals(operatorRole)
                ? inquiry.getBuyerName() : inquiry.getSellerName();
        // 版权分流识别：直查版权确权记录（与建单同源），不用订单状态反推，避免状态机演进后口径漂移
        boolean copyrighted = inquiry.getWorkId() != null
                && copyrightMapper.hasCertificatedCopyright(inquiry.getWorkId());
        notifyService.notifyQuoteAccepted(order.getOrderId(), order.getOrderNo(),
                inquiry.getWorkTitle(), quote.getPrice(), acceptorName, counterpartId, copyrighted);

        return order;
    }

    /**
     * 拒绝报价（甲方 PC = 买方视角）：买方拒绝卖方报价 → 置 rejected。
     */
    @Transactional
    public int rejectQuote(Long quoteId)
    {
        return rejectQuote(quoteId, OPERATOR_ROLE_BUYER);
    }

    /**
     * 拒绝报价（双向）：买方端拒绝卖方报价（pending）；卖方端拒绝买方议价（pending_seller）。
     * 拒绝不会生成订单，询盘仍可继续议价（保持 quoted 议价中）。
     *
     * @param operatorRole 操作端角色：{@link #OPERATOR_ROLE_BUYER} / {@link #OPERATOR_ROLE_SELLER}
     */
    @Transactional
    public int rejectQuote(Long quoteId, String operatorRole)
    {
        SysQuote quote = quoteMapper.selectQuoteById(quoteId);
        if (quote == null)
        {
            throw new RuntimeException("报价不存在: " + quoteId);
        }
        assertCanConfirm(quote, operatorRole, "拒绝");
        // 状态 CAS：并发下对方已接受/拒绝则本次拒绝不生效，避免覆盖终态
        int changed = quoteMapper.updateQuoteStatusCas(quoteId, QUOTE_REJECTED,
                quote.getStatus(), safeGetOperatorName());
        if (changed != 1)
        {
            throw new RuntimeException("该报价已被处理，不可拒绝");
        }
        SysInquiry inquiry = inquiryMapper.selectInquiryById(quote.getInquiryId());
        if (inquiry != null)
        {
            notifyService.notifyQuoteRejected(quote, inquiry, OPERATOR_ROLE_BUYER.equals(operatorRole));
        }
        return changed;
    }

    /**
     * 确认权校验：只能确认「待本方确认的对方报价」。
     * 买方端 → 卖方报价（seller + pending）；卖方端 → 买方议价（buyer + pending_seller）。
     */
    private void assertCanConfirm(SysQuote quote, String operatorRole, String action)
    {
        boolean sellerSide = OPERATOR_ROLE_SELLER.equals(operatorRole);
        String expectedStatus = sellerSide ? QUOTE_PENDING_SELLER : QUOTE_PENDING;
        String expectedQuoter = sellerSide ? QUOTER_ROLE_BUYER : QUOTER_ROLE_SELLER;
        if (!expectedStatus.equals(quote.getStatus()) || !expectedQuoter.equals(quote.getQuoterRole()))
        {
            throw new RuntimeException((sellerSide ? "卖方端" : "买方端") + "仅可" + action
                    + "待本方确认的对方报价（当前报价方: " + quote.getQuoterRole()
                    + "，状态: " + quote.getStatus() + "）");
        }
    }

    /**
     * 询盘可议价守卫（修复 TRADE_INQUIRY_002）：仅 pending（待回复）/ quoted（议价中）的询盘可继续改价/接受报价。
     * deal（已成交）/ closed（已关闭）/ rejected（已拒绝）的询盘不得再议价，否则会出现已成交/已关闭询盘下报价被修改的脏操作。
     */
    private void assertInquiryNegotiable(SysInquiry inquiry, String action)
    {
        String st = inquiry.getStatus();
        if (TradeInquiryService.INQUIRY_STATUS_DEAL.equals(st))
        {
            throw new RuntimeException("询盘已成交，不可" + action);
        }
        if (TradeInquiryService.INQUIRY_STATUS_CLOSED.equals(st))
        {
            throw new RuntimeException("询盘已关闭，不可" + action);
        }
        if (TradeInquiryService.INQUIRY_STATUS_REJECTED.equals(st))
        {
            throw new RuntimeException("询盘已被拒绝，不可" + action);
        }
    }

    /**
     * 议价区间守卫（2026-09-30 用户决策）：作品设置了 negotiable_min/negotiable_max 时，
     * 双方任何出价（卖方报价 / 买方议价 / 修改报价）都必须落在区间内；
     * 只填单边则只约束该边，两边都留空表示不限。作品不存在或已软删除时不阻断主流程。
     */
    private void assertPriceWithinNegotiableRange(Long workId, BigDecimal price, String action)
    {
        if (workId == null || price == null)
        {
            return;
        }
        SysWork work = workMapper.selectWorkById(workId);
        if (work == null)
        {
            return;
        }
        BigDecimal min = work.getNegotiableMin();
        BigDecimal max = work.getNegotiableMax();
        if (min == null && max == null)
        {
            return;
        }
        if (min != null && price.compareTo(min) < 0)
        {
            throw new RuntimeException(action + "金额 " + price.toPlainString() + " 低于作品「"
                    + work.getTitle() + "」的议价下限 " + min.toPlainString() + "，请在议价范围内出价");
        }
        if (max != null && price.compareTo(max) > 0)
        {
            throw new RuntimeException(action + "金额 " + price.toPlainString() + " 高于作品「"
                    + work.getTitle() + "」的议价上限 " + max.toPlainString() + "，请在议价范围内出价");
        }
    }

    /**
     * 安全获取当前操作者名称：APP 端返回 userId，管理端返回 username。
     */
    private String safeGetOperatorName()
    {
        org.springframework.security.core.Authentication auth =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof com.smartscript.platform.user.security.AppIdentityContext identity)
        {
            return String.valueOf(identity.getUserId());
        }
        try
        {
            return SecurityUtils.getUsername();
        }
        catch (Exception e)
        {
            return "system";
        }
    }

    // 仅过期状态需要在返回业务错误时提交，其他建单异常仍整体回滚。
    private static final class ExpiredQuoteException extends RuntimeException
    {
        private ExpiredQuoteException()
        {
            super("报价已过期，不可接受");
        }
    }
}
