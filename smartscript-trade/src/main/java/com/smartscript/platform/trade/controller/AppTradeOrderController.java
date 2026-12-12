package com.smartscript.platform.trade.controller;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import com.smartscript.platform.user.security.AppIdentityContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.smartscript.platform.api.AppApiResponse;
import com.smartscript.platform.trade.domain.SysOrder;
import com.smartscript.platform.trade.service.TradeOrderService;

/**
 * APP端订单接口（C交易域）。
 *
 * 路径：/api/v1/trade/order/*
 * 鉴权：由 APP 域的 Spring Security 链完成（/api/v1/trade/** 已配置）。
 *
 * 订单由接受报价自动生成（见 AppTradeQuoteController.accept），
 * 本 Controller 提供查询与状态流转。
 * 状态机：confirmed(签合同) →双方签署完成自动→ paying →买方付款→ delivering →买方确认收货→ completed。
 */
@RestController
@RequestMapping("/api/v1/trade/order")
public class AppTradeOrderController
{
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AppTradeOrderController.class);

    private final TradeOrderService orderService;
    @org.springframework.beans.factory.annotation.Autowired
    private com.smartscript.platform.trade.service.AlipaySandboxPaymentService sandboxPayment;

    public AppTradeOrderController(TradeOrderService orderService)
    {
        this.orderService = orderService;
    }

    /**
     * 订单列表（按角色 + 状态筛选，分页）。
     *
     * @param role     buyer / seller（必传，决定查买方还是卖方订单）
     * @param status   可选，订单状态精确匹配
     * @param pageNum  页码（从 1 开始）
     * @param pageSize 每页条数
     */
    @GetMapping("/list")
    public AppApiResponse<Map<String, Object>> list(
            @RequestParam String role,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "false") boolean todoOnly,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize)
    {
        Long currentUserId = currentUserId();

        SysOrder query = new SysOrder();
        if ("buyer".equals(role))
        {
            query.setBuyerId(currentUserId);
        }
        else if ("seller".equals(role))
        {
            query.setSellerId(currentUserId);
        }
        else
        {
            return AppApiResponse.fail(400, "角色参数不正确，请刷新后重试");
        }

        if (status != null && !status.isEmpty())
        {
            query.setStatus(status);
        }
        if (todoOnly)
        {
            query.getParams().put("todoOnly", true);
        }
        if (keyword != null && !keyword.isEmpty())
        {
            query.setKeyword(keyword.trim());
        }

        // PageHelper 分页（Mapper 层 LIMIT/OFFSET，不再全量查再截取）
        int safePageNum = Math.max(1, pageNum);
        int safePageSize = Math.max(1, Math.min(100, pageSize));
        PageHelper.startPage(safePageNum, safePageSize);
        List<SysOrder> pageData = orderService.selectOrderList(query);
        PageInfo<SysOrder> pageInfo = new PageInfo<>(pageData);

        List<Map<String, Object>> rows = pageData.stream().map(this::toAppMap).toList();

        Map<String, Object> result = new HashMap<>();
        result.put("total", pageInfo.getTotal());
        result.put("rows", rows);
        return AppApiResponse.ok(result);
    }

    @GetMapping("/activity")
    public AppApiResponse<Map<String, Object>> activity(@RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize)
    {
        Long userId = currentUserId();
        PageHelper.startPage(Math.max(1, pageNum), Math.max(1, Math.min(100, pageSize)));
        List<Map<String, Object>> rows = orderService.selectBuyerActivity(userId);
        return AppApiResponse.ok(Map.of("total", new PageInfo<>(rows).getTotal(), "rows", rows));
    }

    @GetMapping("/purchases")
    public AppApiResponse<Map<String, Object>> purchases(@RequestParam Map<String, String> params,
            @RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "9") int pageSize)
    {
        Map<String, Object> filters = new HashMap<>();
        for (String key : List.of("keyword", "license", "purchaseStatus", "category", "sort", "editedFrom", "editedThrough"))
        {
            String value = params.get(key);
            if (value != null && !value.isBlank()) filters.put(key, value.trim());
        }
        return AppApiResponse.ok(orderService.listBuyerPurchases(currentUserId(), filters, pageNum, pageSize));
    }

    /**
     * 按标价直接购买（直购单）。不经询盘/报价，金额由服务端取：已确权作品按所选授权档标价；
     * 无版权作品单一标价直售（licenseType 可缺省，服务端忽略）。
     *
     * @param body {workId: Long, licenseType?: non_exclusive|exclusive|adaptation}
     *             金额字段一律忽略，不信任客户端。
     */
    @PostMapping("/direct")
    public AppApiResponse<Map<String, Object>> directPurchase(@RequestBody Map<String, Object> body)
    {
        Long currentUserId = currentUserId();
        Long workId = body.get("workId") instanceof Number n ? n.longValue() : null;
        String licenseType = body.get("licenseType") == null ? null : String.valueOf(body.get("licenseType"));
        try
        {
            SysOrder order = orderService.createDirectOrder(workId, licenseType, currentUserId);
            Map<String, Object> data = new HashMap<>();
            data.put("orderId", order.getOrderId());
            data.put("orderNo", order.getOrderNo());
            data.put("status", order.getStatus());
            data.put("licenseType", order.getLicenseType());
            data.put("workId", order.getWorkId());
            data.put("amount", order.getTotalAmount() != null
                    ? order.getTotalAmount().multiply(new BigDecimal("100")).longValue() : null);
            return AppApiResponse.ok(data);
        }
        catch (IllegalArgumentException | IllegalStateException e)
        {
            return AppApiResponse.fail(400, e.getMessage());
        }
    }

    /**
     * 订单详情。校验当前用户是该订单的买方或卖方。
     */
    @GetMapping("/{orderId}")
    public AppApiResponse<Map<String, Object>> detail(@PathVariable Long orderId)
    {
        Long currentUserId = currentUserId();
        SysOrder order = orderService.selectOrderById(orderId);
        if (order == null)
        {
            return AppApiResponse.fail(404, "订单不存在");
        }
        if (!currentUserId.equals(order.getBuyerId()) && !currentUserId.equals(order.getSellerId()))
        {
            return AppApiResponse.fail(403, "无权查看该订单");
        }

        Map<String, Object> data = toAppMap(order);
        return AppApiResponse.ok(data);
    }

    /** 按询盘查关联订单（会话页「查看订单」跳转用）。无订单返回 data=null，越权 403。 */
    @GetMapping("/by-inquiry/{inquiryId}")
    public AppApiResponse<Map<String, Object>> detailByInquiry(@PathVariable Long inquiryId)
    {
        Long currentUserId = currentUserId();
        SysOrder order = orderService.selectOrderByInquiryId(inquiryId);
        if (order == null)
        {
            return AppApiResponse.ok(null);
        }
        if (!currentUserId.equals(order.getBuyerId()) && !currentUserId.equals(order.getSellerId()))
        {
            return AppApiResponse.fail(403, "无权查看该订单");
        }
        Map<String, Object> brief = new HashMap<>();
        brief.put("orderId", order.getOrderId());
        brief.put("orderNo", order.getOrderNo());
        brief.put("status", order.getStatus());
        return AppApiResponse.ok(brief);
    }

    /** 发起支付宝沙箱支付；不会直接推进订单状态。 */
    @PostMapping("/{orderId}/pay")
    public AppApiResponse<Map<String, Object>> pay(@PathVariable Long orderId,
            @RequestParam(name = "refresh", defaultValue = "false") boolean refresh)
    {
        try { return AppApiResponse.ok(sandboxPayment.create(orderId, currentUserId(), refresh)); }
        catch (IllegalArgumentException | IllegalStateException e) { return AppApiResponse.fail(400, e.getMessage()); }
        catch (RuntimeException e) {
            log.error("沙箱支付创建失败 orderId={} type={}", orderId, e.getClass().getSimpleName());
            return AppApiResponse.fail(500, "沙箱支付暂不可用");
        }
    }

    /** 向支付宝查询并验证支付结果后，才推进订单。 */
    @PostMapping("/{orderId}/pay/confirm")
    public AppApiResponse<Map<String, Object>> confirmPayment(@PathVariable Long orderId)
    {
        try { return AppApiResponse.ok(sandboxPayment.confirm(orderId, currentUserId())); }
        catch (IllegalArgumentException | IllegalStateException e) { return AppApiResponse.fail(400, e.getMessage()); }
        catch (RuntimeException e) {
            log.error("沙箱支付确认失败 orderId={} type={}", orderId, e.getClass().getSimpleName());
            return AppApiResponse.fail(500, "沙箱支付暂不可用");
        }
    }

    /** 临时直付：跳过支付宝沙箱，订单直接按已付款进入交割（测试通道，与版权零元直付同性质）。 */
    @PostMapping("/{orderId}/pay/direct-pay")
    public AppApiResponse<Void> directPay(@PathVariable Long orderId)
    {
        Long currentUserId = currentUserId();
        SysOrder order = orderService.selectOrderById(orderId);
        if (order == null)
        {
            return AppApiResponse.fail(404, "订单不存在");
        }
        if (!currentUserId.equals(order.getBuyerId()))
        {
            return AppApiResponse.fail(403, "只有买方可以付款");
        }
        try
        {
            orderService.directPayOrder(orderId, currentUserId);
            return AppApiResponse.ok(null);
        }
        catch (RuntimeException e)
        {
            return AppApiResponse.fail(400, e.getMessage());
        }
    }

    /**
     * 取消订单。仅买方可发起，且限合同未签满、付款前（confirmed，或无合同免签单的 paying 且未实际付款）；
     * 双方已签满或已付款均不可直接取消，细节在服务层收口。
     */
    @PostMapping("/{orderId}/cancel")
    public AppApiResponse<Void> cancel(@PathVariable Long orderId,
                                       @RequestParam(value = "reason", required = false) String reason)
    {
        Long currentUserId = currentUserId();
        SysOrder order = orderService.selectOrderById(orderId);
        if (order == null)
        {
            return AppApiResponse.fail(404, "订单不存在");
        }
        if (!currentUserId.equals(order.getBuyerId()))
        {
            return AppApiResponse.fail(403, "只有买方可以取消订单");
        }
        try
        {
            orderService.cancelOrder(orderId, currentUserId, reason);
            return AppApiResponse.ok(null);
        }
        catch (RuntimeException e)
        {
            return AppApiResponse.fail(400, e.getMessage());
        }
    }

    /**
     * 买方确认收货。订单 delivering → completed，写入作者收益。
     */
    @PostMapping("/{orderId}/complete")
    public AppApiResponse<Void> complete(@PathVariable Long orderId)
    {
        Long currentUserId = currentUserId();
        SysOrder order = orderService.selectOrderById(orderId);
        if (order == null)
        {
            return AppApiResponse.fail(404, "订单不存在");
        }
        if (!currentUserId.equals(order.getBuyerId()))
        {
            return AppApiResponse.fail(403, "只有买方可以确认收货");
        }
        try
        {
            orderService.completeOrder(orderId, currentUserId);
            return AppApiResponse.ok(null);
        }
        catch (RuntimeException e)
        {
            return AppApiResponse.fail(400, e.getMessage());
        }
    }

    private Long currentUserId()
    {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof AppIdentityContext identity)
        {
            return identity.getUserId();
        }
        throw new RuntimeException("未登录或身份上下文异常");
    }

    /**
     * SysOrder → APP 端 Map（金额转分，公共方法避免 list/detail 重复）。
     */
    private Map<String, Object> toAppMap(SysOrder o)
    {
        Map<String, Object> m = new HashMap<>();
        m.put("orderId", o.getOrderId());
        m.put("orderNo", o.getOrderNo());
        m.put("inquiryId", o.getInquiryId());
        m.put("quoteId", o.getQuoteId());
        m.put("workId", o.getWorkId());
        m.put("buyerId", o.getBuyerId());
        m.put("sellerId", o.getSellerId());
        m.put("amount", o.getTotalAmount() != null
                ? o.getTotalAmount().multiply(new BigDecimal("100")).longValue() : null);
        m.put("licenseType", o.getLicenseType());
        m.put("contractId", o.getContractId());
        m.put("status", o.getStatus());
        m.put("cancelReason", o.getRemark());
        m.put("createdAt", o.getCreatedAt());
        m.put("updatedAt", o.getUpdatedAt());
        m.put("workTitle", o.getWorkTitle());
        m.put("workCover", o.getWorkCover());
        m.put("workLastEditedAt", o.getWorkLastEditedAt());
        m.put("buyerName", o.getBuyerName());
        m.put("sellerName", o.getSellerName());
        return m;
    }
}
