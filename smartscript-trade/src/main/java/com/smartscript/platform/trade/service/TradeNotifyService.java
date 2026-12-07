package com.smartscript.platform.trade.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Date;
import java.text.SimpleDateFormat;
import java.math.BigDecimal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.ruoyi.framework.realtime.RealtimePushService;
import com.smartscript.platform.trade.domain.SysDemand;
import com.smartscript.platform.trade.domain.SysDemandStage;
import com.smartscript.platform.trade.domain.SysDemandSubmission;
import com.smartscript.platform.trade.domain.SysInquiry;
import com.smartscript.platform.trade.domain.SysOrder;
import com.smartscript.platform.trade.domain.SysQuote;
import com.smartscript.platform.trade.mapper.AdminNoticeMapper;
import com.smartscript.platform.user.constant.AppAdminConstants;
import com.smartscript.platform.user.service.UserNotificationAdminService;

/**
 * C 交易域：全生命周期站内通知统一出口。
 * <p>
 * 覆盖询盘、报价、合同、订单付款/交割/完成等事件，向对应收件人投递
 * {@link AppAdminConstants#NOTIFICATION_TRANSACTION} 类型站内消息（进 APP「消息」中心）。
 * <p>
 * 设计约束：
 * <ul>
 *   <li><b>通知失败绝不影响业务</b>：每个事件用 REQUIRES_NEW 独立事务投递并吞掉所有异常，
 *       既不会因通知抛错回滚外层业务事务，也不会把业务事务标记为 rollback-only。</li>
 *   <li><b>幂等</b>：每个事件用确定性 requestId（{@code TRD-<事件>-<业务主键>}），
 *       同一事件重复触发只落一条通知，避免并发/重试刷屏。</li>
 *   <li><b>集中收口</b>：所有交易通知文案在此拼装，调用方只传业务主键与收件人，
 *       规避「多写端点各自调通知、漏接导致同类操作时有时缺」的老问题。</li>
 *   <li><b>受众标注</b>：每条通知携带 audience（BUYER/SELLER/BOTH），PC 企业端(买方门户)
 *       与创作者端(卖方门户)按受众过滤收件箱，APP 端不过滤；同一账号身兼买卖两侧时
 *       各门户只看到自己角色视角的通知。</li>
 *   <li><b>平台侧走公告</b>：任务征集只能由平台发布，「需求方」侧的事件收件人是运营自己。
 *       运营只用管理端、没有 App 站内信收件箱，所以这类事件写
 *       {@code audience='ADMIN'} 的管理端公告（沟通 - 公告），不再投 App 收件箱；
 *       创作者侧仍走 App 站内信。</li>
 *   <li><b>多行详情</b>：正文按「事件叙述 → 逐行关键信息（作品/单号/金额/对方/原因）
 *       → 行动指引」拼装；列表 summary 由服务层压平截断，详情页/PC/APP 展示原始换行。</li>
 * </ul>
 */
@Service
public class TradeNotifyService
{
    private static final Logger log = LoggerFactory.getLogger(TradeNotifyService.class);

    private final UserNotificationAdminService notificationService;
    private final AdminNoticeMapper adminNoticeMapper;
    private final TransactionTemplate newTx;

    /**
     * 实时提醒出口（WebSocket）。可选注入：公告主链路只依赖数据库，
     * 没有装配长连接模块（如纯单元测试上下文）时公告照常落库，只是不即时打扰运营。
     */
    @Autowired(required = false)
    private RealtimePushService realtimePush;

    public TradeNotifyService(UserNotificationAdminService notificationService,
            AdminNoticeMapper adminNoticeMapper,
            PlatformTransactionManager transactionManager)
    {
        this.notificationService = notificationService;
        this.adminNoticeMapper = adminNoticeMapper;
        // REQUIRES_NEW：独立于调用方业务事务，通知提交与业务提交解耦
        this.newTx = new TransactionTemplate(transactionManager);
        this.newTx.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
    }

    /** 发起询盘 → 通知卖方及时处理（带作品、买家、预算、意向用途）。 */
    public void notifyInquiryCreated(SysInquiry inquiry)
    {
        Long inquiryId = inquiry.getInquiryId();
        StringBuilder content = new StringBuilder("您收到一条新的合作询盘，请及时处理。\n");
        line(content, "作品", titleOf(inquiry.getWorkTitle()));
        line(content, "询盘编号", inquiry.getInquiryNo());
        line(content, "买家", nameOf(inquiry.getBuyerName()));
        line(content, "授权类型", licenseLabel(inquiry.getLicenseType()));
        line(content, "预算金额", amountText(inquiry.getBudget()));
        line(content, "意向用途", inquiry.getIntendedUse());
        content.append("可前往「询盘」处理：接受后即可进入会话洽谈。");
        push("TRD-INQ-CRT-" + inquiryId, "新的合作询盘", content.toString(),
                "INQUIRY", str(inquiryId), one(inquiry.getSellerId()), "SELLER");
    }

    /** 卖方接受询盘 → 通知买方进入会话洽谈。 */
    public void notifyInquiryAccepted(Long inquiryId, String inquiryNo, String workTitle,
            String sellerName, Long buyerId)
    {
        StringBuilder content = new StringBuilder("好消息：卖方已接受您的询盘，现在可以进入交易会话洽谈报价。\n");
        line(content, "作品", titleOf(workTitle));
        line(content, "询盘编号", inquiryNo);
        line(content, "卖方", nameOf(sellerName));
        content.append("请在会话中与对方沟通需求并接受报价，成交后自动生成订单。");
        push("TRD-INQ-ACC-" + inquiryId, "询盘已被接受", content.toString(),
                "INQUIRY", str(inquiryId), one(buyerId), "BUYER");
    }

    /** 一方接受报价 → 通知另一方订单已生成：有版权进合同签署，无版权直达付款。 */
    public void notifyQuoteAccepted(Long orderId, String orderNo, String workTitle, BigDecimal amount,
            String acceptorName, Long counterpartUserId, boolean copyrighted)
    {
        StringBuilder content = new StringBuilder("对方已接受报价，交易达成一致，授权订单已生成。\n");
        line(content, "作品", titleOf(workTitle));
        line(content, "订单编号", orderNo);
        line(content, "成交金额", amountText(amount));
        line(content, "接受方", nameOf(acceptorName));
        content.append(copyrighted
                ? "下一步请前往「合同」完成双方签署，签署完成后进入付款流程。"
                : "该作品未确权，本次交易免签合同，请前往「订单」直接完成付款。");
        push("TRD-QTE-ACC-" + orderId, "报价已接受，订单已生成", content.toString(),
                "ORDER", str(orderId), one(counterpartUserId), "BOTH");
    }

    /** 买方按标价直购成单 → 通知作者（卖方）：有版权走合同签署，无版权待买方付款。 */
    public void notifyDirectOrderCreated(Long orderId, String orderNo, String workTitle, BigDecimal amount,
            String buyerName, Long sellerUserId, boolean copyrighted)
    {
        StringBuilder content = new StringBuilder("您的作品收到一笔按标价直接购买的订单。\n");
        line(content, "作品", titleOf(workTitle));
        line(content, "订单编号", orderNo);
        line(content, "成交金额", amountText(amount));
        line(content, "买家", nameOf(buyerName));
        content.append(copyrighted
                ? "该作品已确权，请前往「合同」完成双方签署，签署完成后进入付款流程。"
                : "该作品未确权，本次交易免签合同，买方付款后即进入交割。");
        push("TRD-DIR-CRT-" + orderId, "作品收到直购订单", content.toString(),
                "ORDER", str(orderId), one(sellerUserId), "SELLER");
    }

    /**
     * 一方签署合同 → 通知另一方及时完成签署。
     * <p>跳转键用订单主键而非合同主键：各端「去签署」入口都以订单定位合同，
     * 合同主键在 App 侧没有可直达的详情页。
     */
    public void notifyContractSignedByParty(Long contractId, Long orderId, String orderNo, String workTitle,
            BigDecimal amount, String licenseType, String signerName, Long counterpartUserId)
    {
        StringBuilder content = new StringBuilder("对方已完成合同签署，等待您的签署。\n");
        line(content, "作品", titleOf(workTitle));
        line(content, "订单编号", orderNo);
        line(content, "授权类型", licenseLabel(licenseType));
        line(content, "合同金额", amountText(amount));
        line(content, "签署方", nameOf(signerName));
        content.append("请尽快完成本合同签署，双方签署完成后订单将进入付款环节。");
        push("TRD-CTC-SGN-" + contractId, "对方已签署合同", content.toString(),
                "CONTRACT", str(orderId), one(counterpartUserId), "BOTH");
    }

    /** 双方签署完成 → 通知买方付款至托管。 */
    public void notifyContractCompleted(Long orderId, String orderNo, String workTitle,
            BigDecimal amount, String sellerName, Long buyerId)
    {
        StringBuilder content = new StringBuilder("合同已双方签署完成，订单进入付款环节。\n");
        line(content, "作品", titleOf(workTitle));
        line(content, "订单编号", orderNo);
        line(content, "应付金额", amountText(amount));
        line(content, "交易对方", nameOf(sellerName));
        content.append("款项将托管至平台，卖方交割后确认收货即可释放；请尽快前往「订单」完成付款。");
        push("TRD-CTC-CMP-" + orderId, "合同签署完成，待付款", content.toString(),
                "ORDER", str(orderId), one(buyerId), "BUYER");
    }

    /** 买方付款 → 通知卖方订单进入交割。 */
    public void notifyOrderPaid(Long orderId, String orderNo, String workTitle, BigDecimal amount,
            String buyerName, Long sellerId)
    {
        StringBuilder content = new StringBuilder("买方已付款，货款已托管至平台，订单进入交割环节。\n");
        line(content, "作品", titleOf(workTitle));
        line(content, "订单编号", orderNo);
        line(content, "托管金额", amountText(amount));
        line(content, "买方", nameOf(buyerName));
        content.append("请尽快前往「订单」交付作品，买方确认收货后货款将释放至您的收益账户。");
        push("TRD-ORD-PAY-" + orderId, "买方已付款，请交割", content.toString(),
                "ORDER", str(orderId), one(sellerId), "SELLER");
    }

    /** 买方确认收货、订单完成 → 通知买卖双方订单已完成（卖方附加收益结算指引）。 */
    public void notifyOrderCompleted(Long orderId, String orderNo, String workTitle, BigDecimal amount,
            Long buyerId, Long sellerId)
    {
        String buyerContent = "买方已确认收货，交易完成，感谢本次交易。\n"
                + detailLine("作品", titleOf(workTitle))
                + detailLine("订单编号", orderNo)
                + detailLine("成交金额", amountText(amount))
                + "订单详情可在「订单」查看。";
        push("TRD-ORD-CMP-B-" + orderId, "订单已完成", buyerContent,
                "ORDER", str(orderId), one(buyerId), "BUYER");

        String sellerContent = "买方已确认收货，订单交易完成。\n"
                + detailLine("作品", titleOf(workTitle))
                + detailLine("订单编号", orderNo)
                + detailLine("成交金额", amountText(amount))
                + "货款已释放，可前往「收益」页面确认收益并申请结算。";
        push("TRD-ORD-CMP-S-" + orderId, "订单已完成，收益待结算", sellerContent,
                "ORDER", str(orderId), one(sellerId), "SELLER");
    }

    /** 合同签署前任一方取消订单 → 通知对方（带取消原因）。 */
    public void notifyOrderCancelled(Long orderId, String orderNo, String workTitle,
            String cancelActorName, String reason, Long counterpartUserId)
    {
        StringBuilder content = new StringBuilder("对方已在合同签署完成前取消订单，本次交易终止。\n");
        line(content, "作品", titleOf(workTitle));
        line(content, "订单编号", orderNo);
        line(content, "取消方", nameOf(cancelActorName));
        line(content, "取消原因", reason);
        content.append("如有疑问，可与对方沟通了解详情。");
        push("TRD-ORD-CXL-" + orderId, "订单已取消", content.toString(),
                "ORDER", str(orderId), one(counterpartUserId), "BOTH");
    }

    /** 报价/议价提交 → 通知待确认的对方（卖方报价→买方确认；买方议价→卖方确认）。 */
    public void notifyQuoteSubmitted(SysQuote quote, SysInquiry inquiry)
    {
        boolean fromSeller = TradeQuoteService.QUOTER_ROLE_SELLER.equals(quote.getQuoterRole());
        Long receiverId = fromSeller ? inquiry.getBuyerId() : inquiry.getSellerId();
        String actorName = fromSeller ? inquiry.getSellerName() : inquiry.getBuyerName();
        StringBuilder content = new StringBuilder(fromSeller
                ? "卖方已发出报价，等待您的确认。\n"
                : "买方发起议价，等待您确认新报价。\n");
        line(content, "作品", titleOf(inquiry.getWorkTitle()));
        line(content, "询盘编号", inquiry.getInquiryNo());
        line(content, "报价编号", quote.getQuoteNo());
        line(content, "报价金额", amountText(quote.getPrice()));
        line(content, "报价方", nameOf(actorName));
        line(content, "报价说明", quote.getDescription());
        content.append(fromSeller
                ? "请前往「报价」查看明细：接受即生成订单，拒绝可继续沟通议价。"
                : "请前往「报价」查看明细：接受即生成订单，拒绝后可重新报价。");
        // 一行报价仅首次提交时通知；后续 modifyQuote 由 notifyQuoteModified 以修改时刻补键
        push("TRD-QTE-SUB-" + quote.getQuoteId(),
                fromSeller ? "收到新的报价" : "收到新的议价", content.toString(),
                "INQUIRY", str(quote.getInquiryId()), one(receiverId), fromSeller ? "BUYER" : "SELLER");
    }

    /** 待确认报价被对方修改金额/说明 → 通知确认方按最新报价处理。 */
    public void notifyQuoteModified(SysQuote quote, SysInquiry inquiry, String actorName, long modifiedAtMillis)
    {
        boolean toBuyer = TradeQuoteService.QUOTER_ROLE_SELLER.equals(quote.getQuoterRole());
        Long receiverId = toBuyer ? inquiry.getBuyerId() : inquiry.getSellerId();
        StringBuilder content = new StringBuilder("对方修改了待确认的报价，请按最新金额处理。\n");
        line(content, "作品", titleOf(inquiry.getWorkTitle()));
        line(content, "报价编号", quote.getQuoteNo());
        line(content, "最新金额", amountText(quote.getPrice()));
        line(content, "修改方", nameOf(actorName));
        line(content, "报价说明", quote.getDescription());
        content.append("请前往「报价」查看最新明细后接受或拒绝。");
        push("TRD-QTE-MOD-" + quote.getQuoteId() + "-" + modifiedAtMillis, "报价已更新", content.toString(),
                "INQUIRY", str(quote.getInquiryId()), one(receiverId), toBuyer ? "BUYER" : "SELLER");
    }

    /** 一方拒绝报价 → 通知报价方（询盘仍处议价中，可重新报价）。 */
    public void notifyQuoteRejected(SysQuote quote, SysInquiry inquiry, boolean rejectedByBuyer)
    {
        Long receiverId = rejectedByBuyer ? inquiry.getSellerId() : inquiry.getBuyerId();
        String actorName = rejectedByBuyer ? inquiry.getBuyerName() : inquiry.getSellerName();
        StringBuilder content = new StringBuilder(rejectedByBuyer
                ? "您的报价已被买方拒绝，可沟通后重新报价。\n"
                : "买方议价已被卖方拒绝，可沟通后重新报价。\n");
        line(content, "作品", titleOf(inquiry.getWorkTitle()));
        line(content, "询盘编号", inquiry.getInquiryNo());
        line(content, "报价编号", quote.getQuoteNo());
        line(content, "报价金额", amountText(quote.getPrice()));
        line(content, "拒绝方", nameOf(actorName));
        content.append("询盘仍处于议价中，可继续洽谈或重新报价。");
        push("TRD-QTE-REJ-" + quote.getQuoteId(), "报价被拒绝", content.toString(),
                "INQUIRY", str(quote.getInquiryId()), one(receiverId), rejectedByBuyer ? "SELLER" : "BUYER");
    }

    /** 卖方拒绝询盘 → 通知买方。 */
    public void notifyInquiryRejected(SysInquiry inquiry)
    {
        StringBuilder content = new StringBuilder("很抱歉，卖方已拒绝您的询盘，本次洽谈终止。\n");
        line(content, "作品", titleOf(inquiry.getWorkTitle()));
        line(content, "询盘编号", inquiry.getInquiryNo());
        line(content, "卖方", nameOf(inquiry.getSellerName()));
        content.append("如有需要，可重新发起询盘或与对方沟通。");
        push("TRD-INQ-REJ-" + inquiry.getInquiryId(), "询盘已被拒绝", content.toString(),
                "INQUIRY", str(inquiry.getInquiryId()), one(inquiry.getBuyerId()), "BUYER");
    }

    /** 提现审核结果（通过/驳回/小额自动通过）→ 通知申请用户。 */
    public void notifyWithdrawResult(Long withdrawId, String withdrawNo, BigDecimal amount,
            boolean approved, String opinion, Long userId)
    {
        StringBuilder content = new StringBuilder(approved
                ? "您的提现申请已通过审核，款项将按提现渠道转出。\n"
                : "很抱歉，您的提现申请未通过审核，金额已退回可提现余额。\n");
        line(content, "提现单号", withdrawNo);
        line(content, "提现金额", amountText(amount));
        if (!approved)
        {
            line(content, "驳回原因", opinion);
        }
        content.append(approved
                ? "可在「收益-提现记录」查看进度。"
                : "可修正收款账户信息后重新申请提现。");
        push("TRD-WDR-" + withdrawId + "-" + (approved ? "OK" : "NO"),
                approved ? "提现申请已通过" : "提现申请被驳回", content.toString(),
                "WITHDRAW", str(withdrawId), one(userId), "SELLER");
    }

    /** 询盘关闭：主动关闭通知对方，系统过期关闭通知双方。 */
    public void notifyInquiryClosed(SysInquiry inquiry, boolean expired, Long actorId)
    {
        String title = expired ? "询盘已过期关闭" : "询盘已关闭";
        String head = expired ? "您的询盘已超过有效期，系统已自动关闭。\n" : "询盘已被关闭，本次洽谈终止。\n";
        String tail = expired ? "如有需要可重新发起询盘。" : "如有需要，可与对方沟通或重新发起询盘。";
        StringBuilder content = new StringBuilder(head);
        line(content, "作品", titleOf(inquiry.getWorkTitle()));
        line(content, "询盘编号", inquiry.getInquiryNo());
        content.append(tail);
        List<Long> receivers = new ArrayList<>();
        String audience = "BOTH";
        if (!expired && actorId != null)
        {
            // 主动关闭只通知非操作方；操作者身份无法判定时退回双方通知
            if (actorId.equals(inquiry.getBuyerId()))
            {
                receivers = one(inquiry.getSellerId());
                audience = "SELLER";
            }
            else if (actorId.equals(inquiry.getSellerId()))
            {
                receivers = one(inquiry.getBuyerId());
                audience = "BUYER";
            }
        }
        if (receivers.isEmpty())
        {
            List<Long> both = new ArrayList<>();
            both.add(inquiry.getBuyerId());
            both.add(inquiry.getSellerId());
            receivers = both;
        }
        push("TRD-INQ-CLO-" + inquiry.getInquiryId(), title, content.toString(),
                "INQUIRY", str(inquiry.getInquiryId()), receivers, audience);
    }

    // ===== 内部工具 =====

    /**
     * 统一投递：过滤空收件人、REQUIRES_NEW 独立事务、吞异常。audience 标注受众门户。
     * 同一事件两个收件人时按受众拆分为两条（requestId 加收件人后缀），
     * 使 audience 与收件人角色保持一致。
     */
    private void push(String requestId, String title, String content,
            String businessType, String businessId, List<Long> userIds, String audience)
    {
        List<Long> receivers = normalize(userIds);
        if (receivers.isEmpty())
        {
            return;
        }
        // 多收件人且带角色受众：逐个投递，受众取该收件人在本事件中的角色（当前仅订单完成：买方/卖方）
        if (receivers.size() > 1 && !"BOTH".equals(audience))
        {
            throw new IllegalArgumentException("多收件人通知须为 BOTH 或改用分角色投递");
        }
        try
        {
            newTx.executeWithoutResult(status -> notificationService.create(
                    requestId, AppAdminConstants.NOTIFICATION_TRANSACTION, title, content,
                    businessType, businessId, receivers, "system", audience));
        }
        catch (Exception e)
        {
            // 通知失败仅告警，绝不冒泡影响业务事务
            log.warn("交易通知投递失败 requestId={}: {}", requestId, e.getMessage());
        }
    }

    /**
     * 管理端公告投递（运营收件箱）：与 {@link #push} 同样的独立事务 + 吞异常策略。
     * dedupKey 落进 remark，同一事件重复触发只落一条。
     * 真正新增成功（幂等未命中）后给在线后台账号补一帧通知，红点不必等下一轮轮询。
     */
    private void pushAdminNotice(String dedupKey, String title, String content)
    {
        try
        {
            Integer inserted = newTx.execute(status -> adminNoticeMapper.insertIfAbsent(
                    dedupKey, truncateTitle(title), content));
            if (inserted != null && inserted > 0)
            {
                pushAdminNoticeRealtime(dedupKey, title);
            }
        }
        catch (Exception e)
        {
            // 通知失败仅告警，绝不冒泡影响业务事务
            log.warn("管理端公告投递失败 key={}: {}", dedupKey, e.getMessage());
        }
    }

    /**
     * 公告落库已提交，提醒在线后台账号刷新收件箱。
     * 收件人规模是后台账号数（个位数到几十），无需分页；推送异常同样不影响业务。
     */
    private void pushAdminNoticeRealtime(String dedupKey, String title)
    {
        if (realtimePush == null)
        {
            return;
        }
        try
        {
            List<Long> receivers = adminNoticeMapper.selectAdminRecipients();
            if (receivers == null || receivers.isEmpty())
            {
                return;
            }
            realtimePush.pushNotification(null, "ADMIN_NOTICE", title, receivers);
        }
        catch (Exception e)
        {
            log.warn("管理端公告实时提醒失败 key={}: {}", dedupKey, e.getMessage());
        }
    }

    /** notice_title 是 varchar(50)，超长会被数据库拒绝，这里按字符数截断保底。 */
    private String truncateTitle(String title)
    {
        String t = title == null ? "" : title.strip();
        return t.length() <= 50 ? t : t.substring(0, 49) + "…";
    }

    /** 去 null、去重、保序。 */
    private List<Long> normalize(List<Long> userIds)
    {
        List<Long> result = new ArrayList<>();
        if (userIds == null)
        {
            return result;
        }
        LinkedHashSet<Long> distinct = new LinkedHashSet<>();
        for (Long id : userIds)
        {
            if (id != null)
            {
                distinct.add(id);
            }
        }
        result.addAll(distinct);
        return result;
    }

    private List<Long> one(Long userId)
    {
        List<Long> list = new ArrayList<>(1);
        list.add(userId);
        return list;
    }

    /** 金额展示：保留原始精度，去多余尾零（null 返回空，调用侧自动省略该行）。 */
    private String amountText(BigDecimal amount)
    {
        return amount == null ? null : amount.stripTrailingZeros().toPlainString() + " 元";
    }

    /** 授权类型中文标签，与前端展示口径一致。 */
    private String licenseLabel(String licenseType)
    {
        if (licenseType == null || licenseType.isBlank())
        {
            return null;
        }
        switch (licenseType)
        {
            case "exclusive":
                return "独家授权";
            case "non_exclusive":
                return "非独家授权";
            case "adaptation":
                return "改编授权";
            default:
                return licenseType;
        }
    }

    private String titleOf(String title)
    {
        return (title == null || title.isBlank()) ? null : "《" + title + "》";
    }

    private String nameOf(String name)
    {
        return (name == null || name.isBlank()) ? null : "「" + name + "」";
    }

    /** 追加一行关键信息（值为空则整行省略，避免通知里出现空条目）。 */
    private void line(StringBuilder sb, String label, String value)
    {
        if (value == null || value.isBlank())
        {
            return;
        }
        sb.append(detailLine(label, value));
    }

    private String detailLine(String label, String value)
    {
        return "· " + label + "：" + value + "\n";
    }

    private String str(Object v)
    {
        return v == null ? null : String.valueOf(v);
    }

    /** 轮次展示文案“第X轮”。 */
    private String roundText(Integer stageOrder)
    {
        return stageOrder == null ? null : "第" + stageOrder + "轮";
    }

    /** 时长展示“X天Y小时”，为 0 的分量省略，均为 0 返回 null（整行省略）。 */
    private String durationText(Integer days, Integer hours)    {
        int d = days == null ? 0 : days;
        int h = hours == null ? 0 : hours;
        if (d > 0 && h > 0)
        {
            return d + "天" + h + "小时";
        }
        if (d > 0)
        {
            return d + "天";
        }
        return h > 0 ? h + "小时" : null;
    }

    /** 截止时间展示“MM月dd日 HH:mm”，与 APP 记录行同口径。 */
    private String dueText(Date date)
    {
        return date == null ? null : new SimpleDateFormat("MM月dd日 HH:mm").format(date);
    }

    /** 剩余时长展示：不足 1 小时按分钟，避免提醒里出现「剩余 0 小时」。 */
    private String remainingText(long minutes)
    {
        if (minutes < 60)
        {
            return minutes <= 0 ? null : minutes + "分钟";
        }
        return durationText((int) (minutes / 1440), (int) (minutes % 1440 / 60));
    }

    /** 临近截止提醒幂等键里的截止刻度：到分钟即可，重复扫描同一次截止只落一条。 */
    private String dueStamp(Date date)
    {
        return date == null ? "NA" : new SimpleDateFormat("yyMMddHHmm").format(date);
    }

    /** 只到天的日期（sys_demand.deadline 是 DATE 列）：渲染成「10月31日」，不带 00:00 这种伪时刻。 */
    private String dateText(Date date)
    {
        return date == null ? null : new SimpleDateFormat("yyyy年MM月dd日").format(date);
    }

    /** 任务广场：有新投稿时通知平台评审（发布权在平台，运营无 App 收件箱，走管理端公告）。 */
    public void notifyDemandSubmitted(SysDemand demand, SysDemandSubmission sub)
    {
        StringBuilder content = new StringBuilder("征集任务收到新的投稿，请及时评审。\n");
        line(content, "任务", titleOf(demand.getTitle()));
        line(content, "需求编号", demand.getDemandNo());
        line(content, "投稿作品", titleOf(sub.getWorkTitle()));
        line(content, "投稿人", nameOf(sub.getSubmitterName()));
        line(content, "投稿说明", sub.getSubmitMessage());
        content.append("请前往管理端「任务管理 - 投稿评审」查看作品并决定入围或选标。");
        // requestId 用投稿ID做幂等键：同一投稿重试不重复通知，不同投稿各自独立
        pushAdminNotice("TRD-DM-SUB-" + sub.getSubmissionId(),
                "征集任务新投稿", content.toString());
    }

    /** 任务广场：中标通知 → 收件人下一步是在自动创建的询盘里报价，故跳转键用询盘主键。 */
    public void notifySubmissionAccepted(Long submissionId, Long demandId, String demandTitle,
            String workTitle, Long inquiryId, String inquiryNo, Long submitterId)
    {
        StringBuilder content = new StringBuilder("恭喜！您的投稿已被选中，系统已自动创建询盘，请进入报价流程。\n");
        line(content, "任务", titleOf(demandTitle));
        line(content, "投稿作品", titleOf(workTitle));
        line(content, "询盘编号", inquiryNo);
        content.append("请前往「询盘」查看该单并与对方洽谈报价，报价被接受后自动生成订单。");
        push("TRD-DM-ACC-" + submissionId,
                "投稿中标", content.toString(),
                "INQUIRY", str(inquiryId), one(submitterId), "SELLER");
    }

    /** 任务广场：投稿入围 → 通知创作者。 */
    public void notifySubmissionShortlisted(Long submissionId, Long demandId, String demandNo,
            String demandTitle, Long submitterId, String workTitle)
    {
        StringBuilder content = new StringBuilder("您的投稿已入围平台候选名单，请保持联系并等待选标结果。\n");
        line(content, "任务", titleOf(demandTitle));
        line(content, "需求编号", demandNo);
        line(content, "投稿作品", titleOf(workTitle));
        content.append("平台会继续评审或直接选标，选标结果将在此消息通知您；可在「任务广场」查看该任务进展。");
        push("TRD-DM-SHORT-" + submissionId, "投稿已入围", content.toString(),
                "DEMAND", str(demandId), one(submitterId), "SELLER");
    }

    /** 任务广场：投稿被拒绝（单条拒绝或选标时批量落选）→ 通知创作者。 */
    public void notifySubmissionRejected(Long submissionId, Long demandId, String demandNo,
            String demandTitle, Long submitterId, String workTitle, String reason)
    {
        StringBuilder content = new StringBuilder("很遗憾，您的投稿未被本次征集任务选中。\n");
        line(content, "任务", titleOf(demandTitle));
        line(content, "需求编号", demandNo);
        line(content, "投稿作品", titleOf(workTitle));
        line(content, "落选说明", reason);
        content.append("可关注广场其他任务继续投稿，如有疑问可与对方沟通。");
        push("TRD-DM-REJ-" + submissionId, "投稿未选中", content.toString(),
                "DEMAND", str(demandId), one(submitterId), "SELLER");
    }

    /** 交割单：卖方上传交割材料 → 通知买方确认收货（跳转键用订单主键，买方动作在订单里完成）。 */
    public void notifyDeliveryUploaded(Long orderId, Long deliveryId, String deliveryNo, String orderNo,
            String workTitle, BigDecimal amount, String sellerName, Long buyerId)
    {
        StringBuilder content = new StringBuilder("卖方已提交交割材料，等待您确认收货。\n");
        line(content, "作品", titleOf(workTitle));
        line(content, "订单编号", orderNo);
        line(content, "交割单号", deliveryNo);
        line(content, "托管金额", amountText(amount));
        line(content, "卖方", nameOf(sellerName));
        content.append("请前往「订单-交割」核验材料：确认收货后货款将释放给卖方。");
        push("TRD-DLV-UP-" + deliveryId, "卖方已交割，待确认收货", content.toString(),
                "ORDER", str(orderId), one(buyerId), "BUYER");
    }

    /** 任务广场：创作者抢单成功 → 管理端公告告知运营该单已离场、首轮计时开始。 */
    public void notifyDemandClaimed(SysDemand demand)
    {
        StringBuilder content = new StringBuilder("任务已被创作者接单，创作者将按首轮时限交付。\n");
        line(content, "任务", titleOf(demand.getTitle()));
        line(content, "需求编号", demand.getDemandNo());
        line(content, "接单人", nameOf(demand.getAcceptedCreatorName()));
        content.append("请前往管理端「任务管理 - 运营详情」关注交付进度并逐轮验收。");
        // 一个任务只会被成功接单一次，demandId 即天然幂等键
        pushAdminNotice("TRD-DM-CLAIM-" + demand.getDemandId(),
                "任务已被接单", content.toString());
    }

    /** 创作者申请本轮延时 → 管理端公告，请运营及时处理。 */
    public void notifyExtendRequested(Long applyId, SysDemand demand, Integer stageOrder,
            Integer days, Integer hours, String reason)
    {
        StringBuilder content = new StringBuilder("创作者申请延长本轮交付时限，请及时处理。\n");
        line(content, "任务", titleOf(demand.getTitle()));
        line(content, "需求编号", demand.getDemandNo());
        line(content, "轮次", roundText(stageOrder));
        line(content, "申请延时", durationText(days, hours));
        line(content, "申请原因", reason);
        content.append("请前往管理端「任务管理 - 验收进度」处理：同意则本轮截止按申请时长顺延，拒绝则截止时间不变。");
        pushAdminNotice("TRD-DM-EXT-REQ-" + applyId, "创作者申请延时", content.toString());
    }

    /** 延时申请审批结果（平台代需求方处理） → 通知接单创作者。 */
    public void notifyExtendDecided(Long applyId, Long demandId, String demandTitle, Integer stageOrder,
            boolean approved, Integer days, Integer hours, Date newDue, Long creatorId)
    {
        StringBuilder content = new StringBuilder(approved
                ? "您申请的本轮延时已由平台同意。\n"
                : "您申请的本轮延时已被平台拒绝。\n");
        line(content, "任务", titleOf(demandTitle));
        line(content, "轮次", roundText(stageOrder));
        line(content, "申请延时", durationText(days, hours));
        line(content, "新的截止", approved ? dueText(newDue) : null);
        content.append(approved
                ? "本轮截止时间已顺延，请按新时限完成交付。"
                : "本轮截止时间不变，请在截止前完成交付，否则任务将超时终止。");
        push("TRD-DM-EXT-DEC-" + applyId, approved ? "延时申请已同意" : "延时申请已拒绝",
                content.toString(), "DEMAND", str(demandId), one(creatorId), "SELLER");
    }

    /** 延时申请超时未获处理 → 系统自动驳回，通知接单创作者。 */
    public void notifyExtendAutoRejected(Long applyId, Long demandId, String demandTitle, Integer stageOrder,
            Integer days, Integer hours, Long creatorId)
    {
        StringBuilder content = new StringBuilder("您申请的本轮延时因长时间未获处理，已由系统自动驳回。\n");
        line(content, "任务", titleOf(demandTitle));
        line(content, "轮次", roundText(stageOrder));
        line(content, "申请延时", durationText(days, hours));
        content.append("本轮截止时间保持不变，请在截止前完成交付，否则任务将超时终止。");
        push("TRD-DM-EXT-AUTO-" + applyId, "延时申请已自动驳回",
                content.toString(), "DEMAND", str(demandId), one(creatorId), "SELLER");
    }

    /** 平台自主延时（代需求方直接顺延，不经申请） → 通知接单创作者新时限。 */
    public void notifyExtendSelfDone(Long applyId, Long demandId, String demandTitle, Integer stageOrder,
            Integer days, Integer hours, Date newDue, Long creatorId)
    {
        StringBuilder content = new StringBuilder("平台已直接延长本轮交付时限。\n");
        line(content, "任务", titleOf(demandTitle));
        line(content, "轮次", roundText(stageOrder));
        line(content, "延长时长", durationText(days, hours));
        line(content, "新的截止", dueText(newDue));
        content.append("请在新时限内完成本轮交付。");
        push("TRD-DM-EXT-SELF-" + applyId, "平台已延长本轮时限", content.toString(),
                "DEMAND", str(demandId), one(creatorId), "SELLER");
    }

    /**
     * 本轮验收通过、本轮款项已放出 → 通知接单创作者去「收益-待结算」确认入账。
     * requestId 以轮次为键，保证同一轮重复触发只会有一条。
     */
    public void notifyStageSettleCreated(Long demandId, String demandTitle, Integer stageOrder,
            BigDecimal amount, BigDecimal sellerAmount, Long creatorId)
    {
        StringBuilder content = new StringBuilder("您本轮的交付已通过验收，本轮款项已放出。\n");
        line(content, "任务", titleOf(demandTitle));
        line(content, "轮次", roundText(stageOrder));
        line(content, "本轮金额", amountText(amount));
        line(content, "作者实得", amountText(sellerAmount));
        content.append("可前往「收益 - 待结算」确认入账，确认后将计入可提现余额。");
        push("TRD-DM-FUND-" + demandId + "-" + stageOrder, "本轮验收通过，款项已放出",
                content.toString(), "DEMAND", str(demandId), one(creatorId), "SELLER");
    }

    /** 本轮超时未通过 → 任务失败终止：运营侧走管理端公告，创作者侧走 App 站内信。 */
    public void notifyDemandRoundFailed(SysDemand demand, Integer stageOrder,
            String reason, Long creatorId)
    {
        String adminContent = "任务因本轮交付超时未通过而失败终止。\n"
                + detailLine("任务", titleOf(demand.getTitle()))
                + detailLine("需求编号", demand.getDemandNo())
                + detailLine("超时轮次", roundText(stageOrder))
                + detailLine("终止原因", reason)
                + "请与需求方沟通后续处理；如需重新征集，可在管理端重新发布任务。";
        pushAdminNotice("TRD-DM-FAIL-" + demand.getDemandId() + "-" + stageOrder + "-ADMIN",
                "任务超时终止", adminContent);

        String creatorContent = "任务因本轮交付超时未通过而失败终止。\n"
                + detailLine("任务", titleOf(demand.getTitle()))
                + detailLine("超时轮次", roundText(stageOrder))
                + detailLine("终止原因", reason)
                + "已通过验收的轮次仍按结算单入账，未交付轮次不再计入。";
        push("TRD-DM-FAIL-" + demand.getDemandId() + "-" + stageOrder + "-S", "任务超时终止",
                creatorContent, "DEMAND", str(demand.getDemandId()), one(creatorId), "SELLER");
    }

    /**
     * AI 审核通过转人工验收 → 通知需求受理方（运营）处理本轮交付。
     * 列表侧展示事件叙述，详情侧提供需求编号/交付作品/本轮金额/本轮截止/接单人/交付说明 六个关键行。
     * requestId 以 (轮次, 交付提交时刻) 为键：同一轮多次重交付每次都会通知；
     * 同一轮 AI 恢复扫描重复触发因 submittedAt 不变而幂等收敛为一条。
     */
    public void notifyStageReadyForReview(SysDemand demand, SysDemandStage stage)
    {
        StringBuilder content = new StringBuilder("创作者已提交本轮交付并通过 AI 前置审核，请及时人工验收。\n");
        line(content, "任务", titleOf(demand.getTitle()));
        line(content, "需求编号", demand.getDemandNo());
        line(content, "轮次", roundText(stage.getStageOrder()));
        line(content, "交付作品", titleOf(stage.getWorkTitle()));
        line(content, "本轮金额", amountText(stage.getAmount()));
        line(content, "本轮截止", dueText(stage.getDueAt()));
        line(content, "接单人", nameOf(demand.getAcceptedCreatorName()));
        line(content, "交付说明", stage.getDeliverableDesc());
        content.append("可前往管理端「任务管理 - 验收进度」处理：通过则放出本轮款项，驳回则本轮恢复计时等待重交。");
        long submittedAt = stage.getSubmittedAt() != null
                ? stage.getSubmittedAt().getTime() : System.currentTimeMillis();
        pushAdminNotice("TRD-DM-REVIEW-" + demand.getDemandId() + "-" + stage.getStageOrder() + "-" + submittedAt,
                "本轮交付待验收", content.toString());
    }

    /**
     * AI 审核未通过自动打回 → 通知创作者修改后重交。
     * 详情展示需求编号/交付作品/本轮金额/AI 评分/打回原因/本轮截止/交付说明。
     * AI 评分与打回原因作为写入参数显式传递，避免依赖调用侧重新读取时是否已刷新。
     * requestId 键位同 {@link #notifyStageReadyForReview}。
     */
    public void notifyStageRejectedByAi(SysDemand demand, SysDemandStage stage, Integer score, String rejectReason)
    {
        StringBuilder content = new StringBuilder("本轮交付未通过 AI 前置审核，请修改后重新提交。\n");
        line(content, "任务", titleOf(demand.getTitle()));
        line(content, "需求编号", demand.getDemandNo());
        line(content, "轮次", roundText(stage.getStageOrder()));
        line(content, "交付作品", titleOf(stage.getWorkTitle()));
        line(content, "本轮金额", amountText(stage.getAmount()));
        if (score != null)
        {
            line(content, "AI 评分", String.valueOf(score));
        }
        line(content, "打回原因", rejectReason);
        line(content, "本轮截止", dueText(stage.getDueAt()));
        line(content, "交付说明", stage.getDeliverableDesc());
        content.append("请在截止时间前完成重新交付，否则本轮任务将超时终止。");
        long submittedAt = stage.getSubmittedAt() != null
                ? stage.getSubmittedAt().getTime() : System.currentTimeMillis();
        push("TRD-DM-REJ-AI-" + demand.getDemandId() + "-" + stage.getStageOrder() + "-" + submittedAt,
                "本轮 AI 审核未通过", content.toString(),
                "DEMAND", str(demand.getDemandId()), one(demand.getAcceptedCreatorId()), "SELLER");
    }

    /**
     * 平台代需求方人工驳回本轮 → 通知创作者重交。
     * 详情展示需求编号/交付作品/本轮金额/驳回原因/新的截止/需求方/交付说明。
     * reviewedAtMillis 仅作为幂等时间戳，上游 updateReview CAS 已保证同次审核仅一次进入。
     */
    public void notifyStageRejectedByBuyer(SysDemand demand, SysDemandStage stage, String rejectReason,
            Date newDue, long reviewedAtMillis)
    {
        StringBuilder content = new StringBuilder("本轮交付未通过平台验收，请修改后重新提交。\n");
        line(content, "任务", titleOf(demand.getTitle()));
        line(content, "需求编号", demand.getDemandNo());
        line(content, "轮次", roundText(stage.getStageOrder()));
        line(content, "交付作品", titleOf(stage.getWorkTitle()));
        line(content, "本轮金额", amountText(stage.getAmount()));
        line(content, "驳回原因", rejectReason);
        line(content, "新的截止", dueText(newDue));
        line(content, "需求方", nameOf(demand.getClientName()));
        line(content, "交付说明", stage.getDeliverableDesc());
        content.append("请在新截止前完成重新交付，否则本轮任务将超时终止。");
        push("TRD-DM-REJ-BYR-" + demand.getDemandId() + "-" + stage.getStageOrder() + "-" + reviewedAtMillis,
                "本轮验收未通过", content.toString(),
                "DEMAND", str(demand.getDemandId()), one(demand.getAcceptedCreatorId()), "SELLER");
    }

    /**
     * 全部轮次通过 → 任务完成：运营侧走管理端公告，创作者侧走 App 站内信。
     * 运营看到预算与“无待处理项”，创作者额外看到收益入账入口。
     * requestId 以 demandId 单键幂等：上游状态机 `!COMPLETED` 保证整单完成仅触发一次。
     */
    public void notifyDemandCompleted(SysDemand demand)
    {
        String adminContent = "任务已全部轮次验收通过，交易完成。\n"
                + detailLine("任务", titleOf(demand.getTitle()))
                + detailLine("需求编号", demand.getDemandNo())
                + detailLine("预算金额", amountText(demand.getBudget()))
                + detailLine("接单人", nameOf(demand.getAcceptedCreatorName()))
                + "各轮款项已按验收结果结算，本单无待处理项。";
        pushAdminNotice("TRD-DM-DONE-" + demand.getDemandId() + "-ADMIN", "任务已完成", adminContent);

        String creatorContent = "任务已全部轮次验收通过，交易完成。\n"
                + detailLine("任务", titleOf(demand.getTitle()))
                + detailLine("需求编号", demand.getDemandNo())
                + detailLine("预算总额", amountText(demand.getBudget()))
                + detailLine("发布者", nameOf(demand.getClientName()))
                + "收益请前往「收益-待结算」逐轮确认入账。";
        push("TRD-DM-DONE-" + demand.getDemandId() + "-S", "任务已完成",
                creatorContent, "DEMAND", str(demand.getDemandId()), one(demand.getAcceptedCreatorId()), "SELLER");

        // 末轮验收通过 = 交付全量完成，需求方此时才有权查看最终作品
        String buyerContent = "任务已全部轮次验收通过，交易完成。\n"
                + detailLine("任务", titleOf(demand.getTitle()))
                + detailLine("需求编号", demand.getDemandNo())
                + detailLine("预算总额", amountText(demand.getBudget()))
                + detailLine("接单人", nameOf(demand.getAcceptedCreatorName()))
                + "最终作品已可查看，请前往「我的任务-任务详情-最终作品」查阅。";
        push("TRD-DM-DONE-" + demand.getDemandId() + "-B", "任务已完成，可查看最终作品",
                buyerContent, "DEMAND", str(demand.getDemandId()), one(demand.getClientId()), "BUYER");
    }

    /**
     * 买方提交发布申请（新建或驳回后重新提交）→ 管理端公告，请运营审核。
     * 幂等键带提交时刻：同一单重新提交会再次通知运营，否则第二次提交永远排队不到人。
     */
    public void notifyDemandPublishSubmitted(SysDemand demand, long submittedAtMillis, boolean resubmit)
    {
        StringBuilder content = new StringBuilder(resubmit
                ? "需求方修改后重新提交发布申请，请重新审核。\n"
                : "需求方提交了一条任务发布申请，待审核后方可进入任务广场。\n");
        line(content, "任务", titleOf(demand.getTitle()));
        line(content, "需求编号", demand.getDemandNo());
        line(content, "需求方", nameOf(demand.getClientName()));
        line(content, "预算金额", amountText(demand.getBudget()));
        line(content, "征集截止", dateText(demand.getDeadline()));
        content.append("请前往管理端「任务管理」审核：通过后任务发布到广场，驳回后需求方可修改重交。");
        pushAdminNotice("TRD-DM-SUBMIT-" + demand.getDemandId() + "-" + submittedAtMillis,
                resubmit ? "任务发布申请已重新提交" : "任务发布申请待审核", content.toString());
    }

    /**
     * 发布审核结果 → 需求方站内信。通过意味着任务进广场，驳回意味着要去改单重交。
     * 幂等键带审核时刻：同一单可多次「驳回→重交→再驳回」，只按 demandId 会吞掉后续通知。
     */
    public void notifyDemandPublishAudited(SysDemand demand, boolean approved, String auditRemark,
            long auditedAtMillis)
    {
        StringBuilder content = new StringBuilder(approved
                ? "您提交的任务已通过平台审核，已发布到任务广场等待创作者接单。\n"
                : "您提交的任务未通过平台审核。\n");
        line(content, "任务", titleOf(demand.getTitle()));
        line(content, "需求编号", demand.getDemandNo());
        line(content, "审核意见", approved ? null : auditRemark);
        content.append(approved
                ? "后续交付与验收由平台运营代为完成，末轮验收通过后您可查看最终作品。"
                : "请根据审核意见修改任务，修改后重新提交即可再次进入审核。");
        push("TRD-DM-AUDIT-" + demand.getDemandId() + "-" + auditedAtMillis,
                approved ? "任务已通过审核并发布" : "任务审核未通过",
                content.toString(), "DEMAND", str(demand.getDemandId()), one(demand.getClientId()), "BUYER");
    }

    /**
     * 本轮验收通过且存在下一轮 → 通知创作者新一轮已激活，展示截止时间。
     * requestId 以 (轮次, 激活时刻) 为键，同一轮仅触发一次。
     */
    public void notifyNextRoundActivated(SysDemand demand, SysDemandStage nextStage, Date nextDue)
    {
        StringBuilder content = new StringBuilder("上一轮已通过验收，新一轮交付任务已开启，请开始创作。\n");
        line(content, "任务", titleOf(demand.getTitle()));
        line(content, "需求编号", demand.getDemandNo());
        line(content, "新轮次", roundText(nextStage.getStageOrder()));
        line(content, "本轮金额", amountText(nextStage.getAmount()));
        line(content, "本轮截止", dueText(nextDue));
        content.append("请前往「任务详情-交付」查看本轮要求并开始创作，截止前完成交付即可通过 AI 审核进入验收。");
        push("TRD-DM-NEXT-" + demand.getDemandId() + "-" + nextStage.getStageOrder(),
                "新一轮任务已开启", content.toString(),
                "DEMAND", str(demand.getDemandId()), one(demand.getAcceptedCreatorId()), "SELLER");
    }

    /**
     * 本轮交付临近截止 → 提醒接单创作者尽快提交。
     * <p>由定时扫描在剩余 24 小时与 2 小时两个档位各触发一次：requestId 带档位，
     * 同一轮同一档位重复扫描只落一条，跨过两个档位则各得一条。
     * <p>requestId 还带本轮截止时刻：延时批准后 due_at 变化即重新计数，
     * 否则顺延后的新截止点永远不会再提醒（旧键已被占用）。
     *
     * @param horizonHours 触发本次提醒的档位（24 或 2），同时作为幂等键的一部分
     * @param remaining    距截止的剩余时长（分钟），用于正文展示
     */
    public void notifyStageDueSoon(SysDemand demand, SysDemandStage stage, int horizonHours, long remaining)
    {
        StringBuilder content = new StringBuilder("您本轮交付即将到期，请尽快提交。\n");
        line(content, "任务", titleOf(demand.getTitle()));
        line(content, "需求编号", demand.getDemandNo());
        line(content, "轮次", roundText(stage.getStageOrder()));
        line(content, "本轮金额", amountText(stage.getAmount()));
        line(content, "本轮截止", dueText(stage.getDueAt()));
        line(content, "剩余时间", remainingText(remaining));
        content.append("请前往「任务详情-交付」提交本轮成果；逾期未通过验收，本轮任务将超时终止。");
        push("TRD-DM-DUE-" + demand.getDemandId() + "-" + stage.getStageOrder() + "-" + horizonHours + "H"
                        + "-" + dueStamp(stage.getDueAt()),
                "本轮交付即将截止", content.toString(),
                "DEMAND", str(demand.getDemandId()), one(demand.getAcceptedCreatorId()), "SELLER");
    }

    /**
     * 征集关闭（平台手动截止 / 到点自动截止）→ 管理端公告。
     * 关闭使任务脱离可接单集合，运营需要知道这件事：手动关闭由本人操作、其他运营同样需要被告知，
     * 自动关闭由定时任务执行、无人当场可见，两者都必须留一条收件箱记录。
     * 幂等键按关闭方式区分：同一单只能从 open 关闭一次（CAS 保证），重复扫描不会刷屏。
     */
    public void notifyDemandClosed(SysDemand demand, boolean autoClosed)
    {
        String demandNo = demand.getDemandNo();
        StringBuilder content = new StringBuilder();
        content.append(autoClosed
                ? "任务征集到达截止日期仍未被接单，已由系统自动关闭。\n"
                : "平台已手动截止该任务征集。\n");
        line(content, "任务", titleOf(demand.getTitle()));
        line(content, "需求编号", demandNo);
        line(content, "征集截止", dateText(demand.getDeadline()));
        content.append("该任务已从任务广场下架、不可再接单；如需继续征集，请在管理端重新发布。");
        pushAdminNotice("TRD-DM-CLOSE-" + demand.getDemandId() + (autoClosed ? "-AUTO" : "-MANUAL"),
                autoClosed ? "任务征集已自动关闭" : "任务征集已截止", content.toString());
    }
}

