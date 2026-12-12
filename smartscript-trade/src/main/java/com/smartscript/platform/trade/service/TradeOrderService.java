package com.smartscript.platform.trade.service;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Map;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.uuid.Seq;
import com.smartscript.platform.trade.domain.SysEscrow;
import com.smartscript.platform.trade.domain.SysInquiry;
import com.smartscript.platform.trade.domain.SysOrder;
import com.smartscript.platform.trade.domain.SysOrderStatusLog;
import com.smartscript.platform.trade.domain.SysWork;
import com.smartscript.platform.trade.mapper.SysOrderMapper;
import com.smartscript.platform.trade.mapper.SysOrderStatusLogMapper;
import com.smartscript.platform.trade.mapper.SysEscrowMapper;
import com.smartscript.platform.trade.mapper.SysWorkCopyrightMapper;
import com.smartscript.platform.trade.mapper.SysWorkMapper;

/**
 * C module: order query + generation service.
 * C owns order creation + status flow; contract/escrow/settlement belongs to D.
 *
 * 金额规则（用户决策 2026-09-28）：暂不抽成，platformFee=0、splitRate=0、sellerAmount=totalAmount，
 * 满足清单第 6 节金额一致性 total_amount = platform_fee + seller_amount。
 */
@Service
public class TradeOrderService
{
    /** 订单生成后的前置状态（PRD 9.3）：deal 达成即进入 confirmed，本态用于双方签署合同 */
    public static final String ORDER_STATUS_CONFIRMED = "confirmed";
    /** 双方合同签署完成后自动进入：待买方付款 */
    public static final String ORDER_STATUS_PAYING = "paying";
    public static final String ORDER_STATUS_DELIVERING = "delivering";
    public static final String ORDER_STATUS_COMPLETED = "completed";
    /** 遗留状态：仅历史数据只读展示，不再产生 */
    public static final String ORDER_STATUS_CANCELLED = "cancelled";
    public static final String ORDER_STATUS_ESCROW_PENDING = "escrow_pending";

    @Autowired
    private SysOrderMapper orderMapper;

    @Autowired
    private SysOrderStatusLogMapper logMapper;

    /** 确认收货时释放托管资金（D 域托管表，远程待结算模型依赖） */
    @Autowired
    private SysEscrowMapper escrowMapper;

    /** 状态流转用 CAS 定点更新，避免全字段 updateOrder 覆盖并发写入 */
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private org.springframework.beans.factory.ObjectProvider<AlipaySandboxPaymentService> sandboxPayments;

    @Autowired
    private TradeFinanceService financeService;

    @Autowired
    private TradeContractService contractService;

    /** 版权登记发证只读判定（跨域表）：无版权作品成单跳过合同直达付款. */
    @Autowired
    private SysWorkCopyrightMapper copyrightMapper;

    /** 直购按作品三档标价取价（sys_work 只读）. */
    @Autowired
    private SysWorkMapper workMapper;

    /** 交易全生命周期站内通知统一出口。 */
    @Autowired
    private TradeNotifyService notifyService;

    /** 合同被订单动作连带作废时，向双方在线合同页推 status_changed 帧。 */
    @Autowired
    private com.ruoyi.framework.realtime.RealtimePushService realtimePush;

    /** 版权交割：付款进入交割中后建单；确认收货前校验材料。 */
    @Autowired
    @Lazy
    private TradeDeliveryService deliveryService;

    public List<SysOrder> selectOrderList(SysOrder order)
    {
        return orderMapper.selectOrderList(order);
    }

    public List<Map<String, Object>> selectBuyerActivity(Long buyerId)
    {
        return orderMapper.selectBuyerActivity(buyerId);
    }

    public Map<String, Object> listBuyerPurchases(Long buyerId, Map<String, Object> filters, int pageNum, int pageSize)
    {
        PageHelper.startPage(Math.max(1, pageNum), Math.max(1, Math.min(20, pageSize)));
        List<Map<String, Object>> rows = orderMapper.selectBuyerPurchases(buyerId, filters);
        return Map.of("rows", rows, "total", new PageInfo<>(rows).getTotal(),
                "counts", orderMapper.selectBuyerPurchaseCounts(buyerId),
                "genres", orderMapper.selectBuyerPurchaseCategories(buyerId));
    }

    public SysOrder selectOrderById(Long orderId)
    {
        return orderMapper.selectOrderById(orderId);
    }

    /** 按询盘查关联订单（一询一档，幂等键 inquiry_id）；无订单返回 null。 */
    public SysOrder selectOrderByInquiryId(Long inquiryId)
    {
        return inquiryId == null ? null : orderMapper.selectOrderByInquiryId(inquiryId);
    }

    public List<SysOrderStatusLog> selectStatusLogByOrderId(Long orderId)
    {
        return logMapper.selectLogsByOrderId(orderId);
    }

    /** 按作品 ID 查询授权历史（订单列表），供版权资产页调用 */
    public List<SysOrder> selectAuthorizationHistoryByWorkId(Long workId)
    {
        return orderMapper.selectAuthorizationHistoryByWorkId(workId);
    }

    /**
     * 依据询盘生成授权订单（幂等）。转订单与接受报价两条路径共用。
     * 幂等：同一 inquiry_id 已存在订单则直接返回；并由 sys_order.inquiry_id 唯一索引兜底并发。
     * <p>
     * 版权分流：有版权作品维持现状（confirmed + 自动生成合同，双签后进 paying）；
     * 无版权作品成单即 paying（跳过合同全套，买方直接付款）。
     *
     * @param inquiry     询盘
     * @param quoteId     报价 ID（转订单路径传 null）
     * @param totalAmount 订单金额（接受报价传报价 price；转订单传询盘 budget）
     * @param orderType   订单类型：inquiry / quote
     * @param logRemark   状态日志备注
     */
    @Transactional
    public SysOrder generateOrderFromInquiry(SysInquiry inquiry, Long quoteId, BigDecimal totalAmount,
                                             String orderType, String logRemark)
    {
        SysOrder existing = orderMapper.selectOrderByInquiryId(inquiry.getInquiryId());
        if (existing != null)
        {
            return existing;
        }

        BigDecimal total = totalAmount != null ? totalAmount
                : (inquiry.getBudget() != null ? inquiry.getBudget() : BigDecimal.ZERO);

        SysOrder order = new SysOrder();
        order.setOrderNo("ORD" + Seq.getId());
        order.setInquiryId(inquiry.getInquiryId());
        order.setQuoteId(quoteId);
        order.setWorkId(inquiry.getWorkId());
        order.setBuyerId(inquiry.getBuyerId());
        order.setSellerId(inquiry.getSellerId());
        order.setOrderType(orderType);
        order.setLicenseType(inquiry.getLicenseType());
        // 暂不抽成：金额一致性 total = platformFee + sellerAmount
        order.setTotalAmount(total);
        order.setPlatformFee(BigDecimal.ZERO);
        order.setSplitRate(BigDecimal.ZERO);
        order.setSellerAmount(total);
        // 版权分流：有版权 confirmed（待双签合同）；无版权直达 paying（待买方付款）
        boolean copyrighted = inquiry.getWorkId() != null
                && copyrightMapper.hasCertificatedCopyright(inquiry.getWorkId());
        order.setStatus(copyrighted ? ORDER_STATUS_CONFIRMED : ORDER_STATUS_PAYING);
        order.setCreateBy(safeGetOperatorName());
        order.setCreateTime(new Date());
        orderMapper.insertOrder(order);

        SysOrderStatusLog log = new SysOrderStatusLog();
        log.setOrderId(order.getOrderId());
        log.setFromStatus(null);
        log.setToStatus(order.getStatus());
        log.setOperatorId(safeGetOperatorId());
        log.setOperatorRole("admin");
        log.setRemark(copyrighted ? logRemark
                : logRemark + "（无版权作品：跳过合同，成单即进入付款）");
        log.setCreateBy(safeGetOperatorName());
        log.setCreateTime(new Date());
        logMapper.insertLog(log);

        // 自动生成合同：与订单创建同事务，失败即整体回滚。
        // 不再吞异常——若此处放过失败，会建出「无合同、签不了也付不了」的 confirmed 死单（问题3）。
        // 无版权分流：不建合同，付款不依赖签署，不存在死单。
        if (copyrighted)
        {
            String buyerName = inquiry.getBuyerName() != null ? inquiry.getBuyerName() : "买方" + inquiry.getBuyerId();
            String sellerName = inquiry.getSellerName() != null ? inquiry.getSellerName() : "卖方" + inquiry.getSellerId();
            String workTitle = inquiry.getWorkTitle() != null ? inquiry.getWorkTitle() : "作品#" + inquiry.getWorkId();
            contractService.autoGenerateContract(
                    order.getOrderId(), order.getOrderNo(),
                    inquiry.getBuyerId(), inquiry.getSellerId(),
                    buyerName, sellerName, workTitle,
                    total, inquiry.getLicenseType());
        }

        return order;
    }

    /** 历史作品（未落档位表）直购允许的授权类型，与 sys_work 三列定价一一对应。 */
    private static final List<String> DIRECT_LICENSE_TYPES = List.of("non_exclusive", "exclusive", "adaptation");

    /** 作者配置的授权档位（sys_work_license_price）。 */
    private record LicenseTier(String key, String name, BigDecimal price)
    {
    }

    /** 作品当前生效的授权档位：作者自定义档位优先，未落表的历史作品为空。 */
    private List<LicenseTier> licenseTiers(Long workId)
    {
        return jdbc.queryForList(
                "SELECT license_key, license_name, price FROM sys_work_license_price "
                        + "WHERE work_id = ? ORDER BY sort, id",
                workId).stream()
                .map(row -> new LicenseTier(
                        String.valueOf(row.get("license_key")),
                        row.get("license_name") == null ? null : String.valueOf(row.get("license_name")),
                        row.get("price") == null ? null : new BigDecimal(String.valueOf(row.get("price")))))
                .toList();
    }

    /**
     * 按标价直接购买：不经询盘/报价，服务端建单（金额不信任客户端）。
     * 已确权作品按作者配置的授权档位标价取价（licenseType 必填）；无版权作品单一标价直售，
     * 忽略 licenseType、订单不落授权类型。
     * 幂等：同一买家 + 作品 + 授权类型的非取消订单已存在则直接返回该单。
     * 版权分流与 {@link #generateOrderFromInquiry} 一致：有版权 confirmed + 自动合同；无版权直达 paying。
     */
    @Transactional
    public SysOrder createDirectOrder(Long workId, String licenseType, Long buyerId)
    {
        if (workId == null)
        {
            throw new IllegalArgumentException("缺少作品 ID");
        }
        if (buyerId == null)
        {
            throw new IllegalArgumentException("登录状态异常，请重新登录");
        }
        String license = licenseType == null ? "" : licenseType.trim();

        SysWork work = workMapper.selectWorkById(workId);
        if (work == null)
        {
            throw new IllegalArgumentException("作品不存在或已下架");
        }
        if (buyerId.equals(work.getAuthorId()))
        {
            throw new IllegalArgumentException("不能购买自己的作品");
        }
        boolean copyrighted = copyrightMapper.hasCertificatedCopyright(workId);
        // 无版权＝单一标价直售：授权类型无意义，服务端忽略入参按 price 建单；
        // 有版权按作者配置的档位取价（历史作品未落档位表时回落 sys_work 三列）。
        BigDecimal total;
        String licenseName = null;
        if (!copyrighted)
        {
            license = "";
            total = work.getPrice();
        }
        else
        {
            List<LicenseTier> tiers = licenseTiers(workId);
            if (!tiers.isEmpty())
            {
                final String wanted = license;
                LicenseTier tier = tiers.stream()
                        .filter(item -> item.key().equals(wanted))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("授权类型不正确，请重新选择"));
                licenseName = tier.name();
                total = tier.price();
            }
            else
            {
                if (!DIRECT_LICENSE_TYPES.contains(license))
                {
                    throw new IllegalArgumentException("授权类型不正确，请重新选择");
                }
                BigDecimal tier = switch (license)
                {
                    case "non_exclusive" -> work.getPriceNonExclusive();
                    case "exclusive" -> work.getPriceExclusive();
                    default -> work.getPriceAdaptation();
                };
                total = tier != null ? tier : work.getPrice();
            }
        }
        if (total == null || total.compareTo(BigDecimal.ZERO) <= 0)
        {
            throw new IllegalArgumentException("该作品尚未配置标价，请通过询盘议价");
        }

        SysOrder existing = findActiveDirectOrder(workId, buyerId, copyrighted ? license : null);
        if (existing != null)
        {
            return existing;
        }

        SysOrder order = new SysOrder();
        order.setOrderNo("ORD" + Seq.getId());
        order.setWorkId(workId);
        order.setBuyerId(buyerId);
        order.setSellerId(work.getAuthorId());
        order.setOrderType("direct");
        order.setLicenseType(copyrighted ? license : null);
        // 暂不抽成：金额一致性 total = platformFee + sellerAmount
        order.setTotalAmount(total);
        order.setPlatformFee(BigDecimal.ZERO);
        order.setSplitRate(BigDecimal.ZERO);
        order.setSellerAmount(total);
        order.setStatus(copyrighted ? ORDER_STATUS_CONFIRMED : ORDER_STATUS_PAYING);
        order.setCreateBy(safeGetOperatorName());
        order.setCreateTime(new Date());
        orderMapper.insertOrder(order);

        SysOrderStatusLog log = new SysOrderStatusLog();
        log.setOrderId(order.getOrderId());
        log.setFromStatus(null);
        log.setToStatus(order.getStatus());
        log.setOperatorId(buyerId);
        log.setOperatorRole("buyer");
        log.setRemark(copyrighted
                ? "按标价直接购买（" + (licenseName != null ? licenseName : licenseLabel(license)) + "）"
                : "按标价直接购买（无版权直售，单一标价）；跳过合同，成单即进入付款");
        log.setCreateBy(safeGetOperatorName());
        log.setCreateTime(new Date());
        logMapper.insertLog(log);

        String buyerName = nicknameOf(buyerId);
        String sellerName = work.getAuthorName() != null ? work.getAuthorName() : nicknameOf(work.getAuthorId());
        String workTitle = work.getTitle() != null ? work.getTitle() : "作品#" + workId;

        if (copyrighted)
        {
            contractService.autoGenerateContract(
                    order.getOrderId(), order.getOrderNo(),
                    buyerId, work.getAuthorId(),
                    buyerName, sellerName, workTitle,
                    total, license);
        }

        notifyService.notifyDirectOrderCreated(order.getOrderId(), order.getOrderNo(), workTitle,
                total, buyerName, work.getAuthorId(), copyrighted);

        return order;
    }

    /** 同一买家对该作品该授权类型的在售直购单（幂等键，非唯一索引故查询兜底；无版权直售 licenseType 为 null）。 */
    private SysOrder findActiveDirectOrder(Long workId, Long buyerId, String licenseType)
    {
        List<Long> ids = jdbc.queryForList(
                "SELECT order_id FROM sys_order WHERE work_id = ? AND buyer_id = ? AND order_type = 'direct' "
                        + "AND license_type <=> ? AND status <> 'cancelled' ORDER BY order_id DESC LIMIT 1",
                Long.class, workId, buyerId, licenseType);
        return ids.isEmpty() ? null : orderMapper.selectOrderById(ids.get(0));
    }

    private static String licenseLabel(String licenseType)
    {
        return switch (licenseType)
        {
            case "exclusive" -> "独家授权";
            case "adaptation" -> "改编授权";
            default -> "非独家授权";
        };
    }

    /** 昵称查询：直购链路没有询盘对象，从 sys_user 兜底取名用于合同与通知文案。 */
    private String nicknameOf(Long userId)
    {
        if (userId == null)
        {
            return null;
        }
        try
        {
            return jdbc.queryForObject("SELECT nick_name FROM sys_user WHERE user_id = ?", String.class, userId);
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * 双端兼容取操作人 ID：APP 链路 principal 是 AppIdentityContext，
     * PC 链路才是若依 LoginUser；直接调 SecurityUtils 会抛「获取用户账户异常」。
     */
    private Long safeGetOperatorId()
    {
        org.springframework.security.core.Authentication auth =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof com.smartscript.platform.user.security.AppIdentityContext identity)
        {
            return identity.getUserId();
        }
        try
        {
            return SecurityUtils.getUserId();
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * 双端兼容取操作人名称：同 {@link #safeGetOperatorId()}。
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

    /**
     * 买方付款。订单 paying → delivering（付款不再创建托管记录，仅推进状态）。
     * <p>
     * 前置：订单已由合同双签自动流转至 paying。
     */
    @Transactional
    public void payOrder(Long orderId, Long operatorId)
    {
        SysOrder order = orderMapper.selectOrderById(orderId);
        if (order == null)
        {
            throw new RuntimeException("订单不存在");
        }
        // 纵深防御：service 层同样校验操作人必须是买方，与 completeOrder 对称，
        // 不再单靠 Controller 兜底（问题6）。
        if (operatorId == null || !operatorId.equals(order.getBuyerId()))
        {
            throw new RuntimeException("只有买方可以付款");
        }
        if (!ORDER_STATUS_PAYING.equals(order.getStatus()))
        {
            throw new RuntimeException("当前订单状态不可付款，需为 paying");
        }

        // CAS 落库：仅 paying 可付款，防并发重复
        int changed = jdbc.update("UPDATE sys_order SET status = ?, pay_time = NOW(), update_by = ?, update_time = NOW() "
                + "WHERE order_id = ? AND status = ?",
                ORDER_STATUS_DELIVERING, safeGetOperatorName(), orderId, ORDER_STATUS_PAYING);
        if (changed != 1)
        {
            throw new RuntimeException("订单状态已变化，请刷新后重试");
        }

        SysOrderStatusLog log = new SysOrderStatusLog();
        log.setOrderId(orderId);
        log.setFromStatus(ORDER_STATUS_PAYING);
        log.setToStatus(ORDER_STATUS_DELIVERING);
        log.setOperatorId(safeGetOperatorId());
        log.setOperatorRole("buyer");
        log.setRemark("买方付款完成，订单进入交割");
        log.setCreateBy(safeGetOperatorName());
        log.setCreateTime(new Date());
        logMapper.insertLog(log);

        SysOrder refreshed = orderMapper.selectOrderById(orderId);
        deliveryService.createDeliveryForOrder(refreshed != null ? refreshed : order);

        // 买方付款 → 通知卖方订单进入交割
        notifyService.notifyOrderPaid(orderId, order.getOrderNo(), order.getWorkTitle(),
                order.getTotalAmount(), order.getBuyerName(), order.getSellerId());
    }

    /**
     * 测试直付：跳过支付宝沙箱，按已付款直接推进订单（与版权零元直付同性质）。
     * 顺带作废该订单尚未支付的沙箱收款记录，避免旧码在后续查单里被误结算。
     */
    @Transactional
    public void directPayOrder(Long orderId, Long buyerId)
    {
        payOrder(orderId, buyerId);
        jdbc.update("UPDATE sandbox_alipay_payment SET status='CLOSED' WHERE order_id=? AND status='PENDING'", orderId);
    }

    /**
     * 买方确认收货。订单 delivering → completed，写入作者收益。
     */
    @Transactional
    public void completeOrder(Long orderId, Long operatorId)
    {
        SysOrder order = orderMapper.selectOrderById(orderId);
        if (order == null)
        {
            throw new RuntimeException("订单不存在");
        }
        if (!ORDER_STATUS_DELIVERING.equals(order.getStatus()))
        {
            throw new RuntimeException("当前订单状态不可确认完成，需为 delivering");
        }
        // 校验操作人是买方
        if (!order.getBuyerId().equals(operatorId))
        {
            throw new RuntimeException("只有买方可以确认收货");
        }

        deliveryService.prepareForComplete(orderId);

        // CAS 落库：仅 delivering 可完成，并发重复调用（双击/重试）在此拦截，
        // 确保后续收益入账仅执行一次
        int changed = jdbc.update("UPDATE sys_order SET status = ?, complete_time = ?, update_by = ?, update_time = NOW() "
                + "WHERE order_id = ? AND status = ?",
                ORDER_STATUS_COMPLETED, new Date(), safeGetOperatorName(), orderId, ORDER_STATUS_DELIVERING);
        if (changed != 1)
        {
            throw new RuntimeException("订单状态已变化，请刷新后重试");
        }

        // 释放托管
        SysEscrow escrow = escrowMapper.selectEscrowByOrderId(orderId);
        if (escrow != null && "escrowed".equals(escrow.getStatus()))
        {
            escrow.setStatus("released");
            escrow.setReleaseTime(new Date());
            escrow.setReleaseReason("买方确认收货，资金释放给卖方");
            escrow.setUpdateBy(safeGetOperatorName());
            escrow.setUpdateTime(new Date());
            escrowMapper.updateEscrow(escrow);
        }

        // 到账前先生成待结算单，作者确认后再入账（不直接 creditSellerIncome）
        // 重新查询以带上作品标题等展示字段
        SysOrder settledOrder = orderMapper.selectOrderById(orderId);
        financeService.createPendingSettle(settledOrder != null ? settledOrder : order);

        SysOrderStatusLog log = new SysOrderStatusLog();
        log.setOrderId(orderId);
        log.setFromStatus(ORDER_STATUS_DELIVERING);
        log.setToStatus(ORDER_STATUS_COMPLETED);
        log.setOperatorId(operatorId);
        log.setOperatorRole("buyer");
        log.setRemark("买方确认收货，订单完成，资金已释放，待卖家确认收益结算");
        log.setCreateBy(safeGetOperatorName());
        log.setCreateTime(new Date());
        logMapper.insertLog(log);

        // 买方确认收货、订单完成 → 通知买卖双方（按受众拆分为两条，文案各带角色指引）
        notifyService.notifyOrderCompleted(orderId, order.getOrderNo(), order.getWorkTitle(),
                order.getTotalAmount(), order.getBuyerId(), order.getSellerId());
    }

    /**
     * 取消订单（问题4）：仅「合同未签满」时可取消——待签署（confirmed）与免签单待付款（paying 且 pay_time 为空、无合同）。
     * 无版权分流后新单成即 paying，若仅放行 confirmed 则此类免签单永不可取消；但有合同的 paying 即双方已签满，
     * 签满后合同已成立，任何一方均不可直接取消（须平台介入处理），一旦实际付款（转 delivering）同样锁定。
     * <p>
     * 仅买方可发起，卖方一律不可取消；CAS 落库（仅 confirmed/paying-未付款 可取消，防并发与付款竞态）；
     * 连带作废该订单下尚未签满的合同，避免残留合同被签署后试图把已取消订单推回 paying。
     *
     * @param operatorId 操作人（须为买方）
     * @param reason     取消原因，落 sys_order.remark
     */
    @Transactional
    public void cancelOrder(Long orderId, Long operatorId, String reason)
    {
        SysOrder order = orderMapper.selectOrderById(orderId);
        if (order == null)
        {
            throw new RuntimeException("订单不存在");
        }
        if (operatorId == null || !operatorId.equals(order.getBuyerId()))
        {
            throw new RuntimeException("只有买方可以在付款前取消订单");
        }
        // 合同双方已签满（completed/archived）即不可直接取消：paying 且有合同正是签满后的状态，
        // 不能与免签单（paying、无合同）混为一谈放行未付款取消。
        // 与签署保持合同 → 订单的锁顺序，等待中的取消不能跨过最后一签。
        List<Long> voidedContractIds = jdbc.queryForList(
                "SELECT contract_id FROM sys_contract WHERE order_id = ? AND status IN ('pending', 'partial_signed') FOR UPDATE",
                Long.class, orderId);
        if (hasSignedContract(orderId))
        {
            throw new RuntimeException("合同双方已签署完成，订单不可直接取消，如需终止请联系平台处理");
        }
        String prevStatus = order.getStatus();
        boolean cancellable = ORDER_STATUS_CONFIRMED.equals(prevStatus)
                || (ORDER_STATUS_PAYING.equals(prevStatus) && order.getPayTime() == null);
        if (!cancellable)
        {
            throw new RuntimeException("订单已付款或已进入后续环节，不可取消，当前状态: " + prevStatus);
        }

        // 必须仍为读到的原状态。免签单也不能带有待签合同。
        if (ORDER_STATUS_PAYING.equals(prevStatus) && !voidedContractIds.isEmpty())
        {
            throw new RuntimeException("订单存在合同，请刷新后重试");
        }
        String actor = safeGetOperatorName();
        int changed = jdbc.update("UPDATE sys_order SET status = ?, remark = ?, update_by = ?, update_time = NOW() "
                + "WHERE order_id = ? AND status = ? AND pay_time IS NULL",
                ORDER_STATUS_CANCELLED, reason, actor, orderId, prevStatus);
        if (changed != 1)
        {
            throw new RuntimeException("订单状态已变化，请刷新后重试");
        }

        // 连带作废尚未签满的合同（pending/partial_signed），彻底切断后续签署驱动订单的回退路径；
        // 作废后向双方在线合同页推 status_changed，正在浏览/签署/编辑的页面即时弹窗锁定
        if (ORDER_STATUS_PAYING.equals(prevStatus))
        {
            sandboxPayments.getObject().closePendingForCancellation(orderId);
        }
        jdbc.update("UPDATE sys_contract SET status = 'cancelled', update_time = NOW() "
                + "WHERE order_id = ? AND status IN ('pending', 'partial_signed')", orderId);
        for (Long voidedId : voidedContractIds)
        {
            realtimePush.pushContractEventAfterCommit("status_changed", voidedId, orderId, null,
                    operatorId, java.util.Arrays.asList(order.getBuyerId(), order.getSellerId()));
        }

        SysOrderStatusLog log = new SysOrderStatusLog();
        log.setOrderId(orderId);
        log.setFromStatus(prevStatus);
        log.setToStatus(ORDER_STATUS_CANCELLED);
        log.setOperatorId(operatorId);
        log.setOperatorRole("buyer");
        log.setRemark("合同签署前取消订单" + (reason != null && !reason.isBlank() ? "：" + reason : ""));
        log.setCreateBy(actor);
        log.setCreateTime(new Date());
        logMapper.insertLog(log);

        // 取消 → 通知对方（未发起取消的那一方），带取消方昵称与原因
        boolean byBuyer = operatorId.equals(order.getBuyerId());
        Long counterpartId = byBuyer ? order.getSellerId() : order.getBuyerId();
        String actorName = byBuyer ? order.getBuyerName() : order.getSellerName();
        notifyService.notifyOrderCancelled(orderId, order.getOrderNo(), order.getWorkTitle(),
                actorName, reason, counterpartId);
    }

    /** 该订单下是否存在已签满的合同（completed/archived）：签满即合同成立，订单不可再直接取消。 */
    private boolean hasSignedContract(Long orderId)
    {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_contract WHERE order_id = ? AND status IN ('completed', 'archived')",
                Integer.class, orderId);
        return count != null && count > 0;
    }
}
