package com.smartscript.platform.trade.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.alipay.api.AlipayApiException;
import com.alipay.api.AlipayClient;
import com.alipay.api.DefaultAlipayClient;
import com.alipay.api.domain.AlipayTradeCloseModel;
import com.alipay.api.domain.AlipayTradePrecreateModel;
import com.alipay.api.domain.AlipayTradeQueryModel;
import com.alipay.api.request.AlipayTradeCloseRequest;
import com.alipay.api.request.AlipayTradePrecreateRequest;
import com.alipay.api.request.AlipayTradeQueryRequest;
import com.alipay.api.response.AlipayTradePrecreateResponse;
import com.alipay.api.response.AlipayTradeQueryResponse;
import com.smartscript.platform.trade.domain.SysOrder;

/** 官方支付宝沙箱：仅对隔离数据库或显式授权的开发数据库开放。 */
@Service
public class AlipaySandboxPaymentService {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AlipaySandboxPaymentService.class);
    static final String GATEWAY = "https://openapi-sandbox.dl.alipaydev.com/gateway.do";

    /** 扫码收款单号超过该时长视为可能失效，再次发起时自动换新码。 */
    private static final long QR_STALE_MILLIS = 10 * 60 * 1000L;
    private final JdbcTemplate jdbc;
    private final TradeOrderService orders;
    private final boolean enabled;
    private final String appId;
    private final String privateKey;
    private final String publicKey;
    @Value("${APP_ALIPAY_SANDBOX_ALLOWED_DATABASES:}")
    private String allowedDatabases;
    @Value("${APP_ALIPAY_SANDBOX_NOTIFY_URL:}")
    private String notifyUrl;

    public AlipaySandboxPaymentService(JdbcTemplate jdbc, TradeOrderService orders,
            @Value("${APP_ALIPAY_SANDBOX_ENABLED:false}") boolean enabled,
            @Value("${APP_ALIPAY_SANDBOX_APP_ID:}") String appId,
            @Value("${APP_ALIPAY_SANDBOX_PRIVATE_KEY:}") String privateKey,
            @Value("${APP_ALIPAY_SANDBOX_PUBLIC_KEY:}") String publicKey) {
        this.jdbc = jdbc; this.orders = orders; this.enabled = enabled;
        this.appId = appId; this.privateKey = privateKey; this.publicKey = publicKey;
    }

    void requireSandbox() {
        if (!enabled || appId.isBlank() || privateKey.isBlank() || publicKey.isBlank())
            throw new IllegalStateException("支付宝沙箱尚未配置");
        String database = jdbc.queryForObject("SELECT DATABASE()", String.class);
        String normalized = database == null ? "" : database.trim().toLowerCase(java.util.Locale.ROOT);
        boolean isolated = normalized.endsWith("_sandbox");
        boolean explicitlyAllowed = allowedDatabases != null && java.util.Arrays.stream(allowedDatabases.split(","))
                .map(name -> name.trim().toLowerCase(java.util.Locale.ROOT))
                .anyMatch(normalized::equals);
        if (normalized.isEmpty() || (!isolated && !explicitlyAllowed))
            throw new IllegalStateException("支付宝沙箱仅允许使用隔离库或明确授权的开发库");
    }

    private SysOrder buyerOrder(Long orderId, Long buyerId) {
        // 先锁订单，再锁支付流水，与取消、直付保持一致。
        jdbc.queryForList("SELECT order_id FROM sys_order WHERE order_id=? AND buyer_id=? FOR UPDATE",
                Long.class, orderId, buyerId);
        SysOrder order = orders.selectOrderById(orderId);
        if (order == null || buyerId == null || !buyerId.equals(order.getBuyerId()))
            throw new IllegalArgumentException("订单不存在或无权付款");
        return order;
    }

    AlipayClient client() {
        return new DefaultAlipayClient(GATEWAY, appId, privateKey, "json", "UTF-8", publicKey, "RSA2");
    }

    /** 旧收款码是否可能已失效；没有落时间戳的记录按不过期处理，交由「刷新」按钮换号。 */
    private static boolean isStale(Object updatedAt) {
        return updatedAt instanceof java.util.Date date
                && date.getTime() < System.currentTimeMillis() - QR_STALE_MILLIS;
    }

    /** 仅在渠道确认关闭后才能放弃原单号。 */
    private boolean closeTrade(Long orderId, String outTradeNo) {
        try {
            AlipayTradeCloseModel model = new AlipayTradeCloseModel();
            model.setOutTradeNo(outTradeNo);
            AlipayTradeCloseRequest request = new AlipayTradeCloseRequest();
            request.setBizModel(model);
            var response = client().execute(request);
            if (response.isSuccess() && outTradeNo.equals(response.getOutTradeNo())) return true;
            log.warn("沙箱关单未确认 orderId={} code={}", orderId, response.getSubCode());
        } catch (AlipayApiException e) {
            log.warn("沙箱关单异常 orderId={} code={}", orderId, e.getErrCode());
        }
        return false;
    }

    private AlipayTradeQueryResponse queryTrade(String outTradeNo) throws AlipayApiException {
        AlipayTradeQueryModel model = new AlipayTradeQueryModel();
        model.setOutTradeNo(outTradeNo);
        AlipayTradeQueryRequest request = new AlipayTradeQueryRequest();
        request.setBizModel(model);
        return client().execute(request);
    }

    /** 调用方持有订单锁。渠道状态不明时回滚取消，保留原流水供查单。 */
    void closePendingForCancellation(Long orderId) {
        List<String> pending = jdbc.queryForList("SELECT out_trade_no FROM sandbox_alipay_payment "
                + "WHERE order_id=? AND status='PENDING' FOR UPDATE", String.class, orderId);
        if (pending.isEmpty()) return;
        requireSandbox();
        String outTradeNo = pending.get(0);
        if (!closeTrade(orderId, outTradeNo)) {
            // 关单时可能仅丢失了响应。仅在查到同一笔交易确已关闭时继续取消。
            try {
                var response = queryTrade(outTradeNo);
                if (!response.isSuccess() || !outTradeNo.equals(response.getOutTradeNo()))
                    throw new IllegalStateException("无法核实支付状态，订单未取消，请恢复连接后重试");
                String status = response.getTradeStatus();
                if ("TRADE_SUCCESS".equals(status) || "TRADE_FINISHED".equals(status))
                    throw new IllegalStateException("该笔交易已付款，订单未取消，请查询支付结果");
                if (!"TRADE_CLOSED".equals(status))
                    throw new IllegalStateException("支付尚未关闭，订单未取消，请稍后重试");
            } catch (AlipayApiException e) {
                log.warn("取消订单复查异常 orderId={} code={}", orderId, e.getErrCode());
                throw new IllegalStateException("暂时无法连接支付渠道，订单未取消，请恢复连接后重试");
            }
        }
        int changed = jdbc.update("UPDATE sandbox_alipay_payment SET status='CLOSED' "
                + "WHERE order_id=? AND out_trade_no=? AND status='PENDING'", orderId, outTradeNo);
        if (changed != 1) throw new IllegalStateException("支付状态已变化，订单未取消，请刷新后重试");
    }

    @Transactional
    public Map<String, Object> create(Long orderId, Long buyerId) {
        return create(orderId, buyerId, false);
    }

    /**
     * 生成扫码收款二维码。同一订单重复发起时，若旧单号已超过 {@link #QR_STALE_MILLIS}
     * 或前端点了「刷新」，先查单结算旧码（可能已被扫付），再换新商户单号重新预下单，
     * 避免反复展示支付宝侧早已失效的收款码。
     */
    @Transactional
    public Map<String, Object> create(Long orderId, Long buyerId, boolean refresh) {
        requireSandbox();
        SysOrder order = buyerOrder(orderId, buyerId);
        if (!TradeOrderService.ORDER_STATUS_PAYING.equals(order.getStatus()))
            throw new IllegalStateException("当前订单状态不可付款");
        BigDecimal amount = order.getTotalAmount();
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2)
            throw new IllegalStateException("订单金额无效");
        String candidate = "SSSB" + java.util.UUID.randomUUID().toString().replace("-", "");
        jdbc.update("INSERT INTO sandbox_alipay_payment(order_id,out_trade_no,buyer_id,amount) VALUES(?,?,?,?) "
                + "ON DUPLICATE KEY UPDATE order_id=order_id", orderId, candidate, buyerId, amount);
        Map<String, Object> row = jdbc.queryForMap("SELECT out_trade_no,buyer_id,amount,status,updated_at FROM sandbox_alipay_payment WHERE order_id=? FOR UPDATE", orderId);
        if (((Number) row.get("buyer_id")).longValue() != buyerId || amount.compareTo((BigDecimal) row.get("amount")) != 0)
            throw new IllegalStateException("支付记录与订单不一致");
        String outTradeNo = (String) row.get("out_trade_no");
        String status = (String) row.get("status");
        boolean closed = "CLOSED".equals(status);
        if (!closed && !"PENDING".equals(status)) throw new IllegalStateException("订单已支付");
        if (refresh || closed || isStale(row.get("updated_at")))
        {
            if (!closed)
            {
                // 换号前先查一次旧单：旧码若已被扫付，就地结算并把结算结果返回前端，
                // 此处不能抛异常，否则同事务内的结算会被回滚，钱到账却漏单。
                Map<String, Object> settled = confirm(orderId, buyerId);
                if (Boolean.TRUE.equals(settled.get("paid"))) return settled;
                // 支付宝侧还活着的旧单要主动关掉，旧码才真正失效
                if (!Boolean.TRUE.equals(settled.get("closed")) && !closeTrade(orderId, outTradeNo)) {
                    // 可能在第一次查单后已扫码成功，不能把旧号覆盖掉。
                    settled = confirm(orderId, buyerId);
                    if (Boolean.TRUE.equals(settled.get("paid"))) return settled;
                    if (!Boolean.TRUE.equals(settled.get("closed")))
                        throw new IllegalStateException("旧支付状态未确认，请稍后查询支付结果");
                }
            }
            jdbc.update("UPDATE sandbox_alipay_payment SET out_trade_no=?,status='PENDING',trade_no=NULL,updated_at=NOW() "
                    + "WHERE order_id=? AND status IN ('PENDING','CLOSED')", candidate, orderId);
            outTradeNo = candidate;
        }
        try {
            AlipayTradePrecreateModel model = new AlipayTradePrecreateModel();
            model.setOutTradeNo(outTradeNo); model.setTotalAmount(amount.toPlainString());
            model.setSubject("剧云策沙箱订单 " + orderId);
            AlipayTradePrecreateRequest request = new AlipayTradePrecreateRequest(); request.setBizModel(model);
            if (notifyUrl != null && !notifyUrl.isBlank()) {
                if (!notifyUrl.startsWith("https://")) throw new IllegalStateException("沙箱通知地址必须使用 HTTPS");
                request.setNotifyUrl(notifyUrl);
            }
            AlipayTradePrecreateResponse response = client().execute(request);
            if (!response.isSuccess() || !outTradeNo.equals(response.getOutTradeNo()) || response.getQrCode() == null || response.getQrCode().isBlank())
                throw new IllegalStateException("支付宝沙箱创建支付失败，请检查沙箱配置");
            return Map.of("qrCode", response.getQrCode(), "sandbox", true);
        } catch (AlipayApiException e) {
            log.warn("沙箱预下单异常 orderId={} code={}", orderId, e.getErrCode());
            throw new IllegalStateException("支付宝沙箱服务暂不可用");
        }
    }

    /** 验证支付宝通知后，仍以支付宝主动查单结果为准。 */
    public boolean processNotification(Map<String, String> params) {
        requireSandbox();
        Long orderId = null;
        try {
            if (!appId.equals(params.get("app_id")) || !"RSA2".equals(params.get("sign_type")) ||
                    !com.alipay.api.internal.util.AlipaySignature.rsaCheckV1(new java.util.HashMap<>(params), publicKey, "UTF-8", "RSA2")) return false;
            String status = params.get("trade_status");
            if (!"TRADE_SUCCESS".equals(status) && !"TRADE_FINISHED".equals(status)) return true;
            String outTradeNo = params.get("out_trade_no");
            if (outTradeNo == null || outTradeNo.isBlank()) return false;
            List<Map<String,Object>> rows = jdbc.queryForList("SELECT order_id,buyer_id FROM sandbox_alipay_payment WHERE out_trade_no=?", outTradeNo);
            if (rows.size() != 1) return false;
            Map<String,Object> row = rows.get(0);
            orderId = ((Number) row.get("order_id")).longValue();
            return Boolean.TRUE.equals(self.getObject().confirm(orderId, ((Number) row.get("buyer_id")).longValue()).get("paid"));
        } catch (Exception e) {
            log.warn("沙箱支付通知处理失败 orderId={} type={}", orderId, e.getClass().getSimpleName());
            return false;
        }
    }

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.beans.factory.ObjectProvider<AlipaySandboxPaymentService> self;

    @Transactional
    public Map<String, Object> confirm(Long orderId, Long buyerId) {
        requireSandbox();
        SysOrder order = buyerOrder(orderId, buyerId);
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT out_trade_no,buyer_id,amount,status FROM sandbox_alipay_payment WHERE order_id=? FOR UPDATE", orderId);
        if (rows.isEmpty()) throw new IllegalStateException("请先发起沙箱支付");
        Map<String,Object> row = rows.get(0);
        if (((Number) row.get("buyer_id")).longValue() != buyerId || order.getTotalAmount() == null
                || order.getTotalAmount().compareTo((BigDecimal) row.get("amount")) != 0)
            throw new IllegalStateException("支付记录与订单不一致");
        if ("PAID".equals(row.get("status"))) return Map.of("paid", true, "sandbox", true);
        String outTradeNo = (String) row.get("out_trade_no");
        try {
            AlipayTradeQueryResponse response = queryTrade(outTradeNo);
            if (!response.isSuccess()) {
                if ("ACQ.TRADE_NOT_EXIST".equals(response.getSubCode())) return Map.of("paid", false, "sandbox", true);
                throw new IllegalStateException("支付宝沙箱查询失败，请检查配置后重试");
            }
            String status = response.getTradeStatus();
            if ("TRADE_CLOSED".equals(status)) {
                if (!outTradeNo.equals(response.getOutTradeNo())) throw new IllegalStateException("支付宝返回的订单不匹配");
                jdbc.update("UPDATE sandbox_alipay_payment SET status='CLOSED' WHERE order_id=? AND status='PENDING'", orderId);
                return Map.of("paid", false, "closed", true, "sandbox", true);
            }
            if (!"TRADE_SUCCESS".equals(status) && !"TRADE_FINISHED".equals(status))
                return Map.of("paid", false, "sandbox", true);
            if (!outTradeNo.equals(response.getOutTradeNo()) || response.getTradeNo() == null || response.getTradeNo().isBlank()
                    || response.getTotalAmount() == null || order.getTotalAmount().compareTo(new BigDecimal(response.getTotalAmount())) != 0)
                throw new IllegalStateException("支付宝返回的订单或金额不匹配");
            orders.payOrder(orderId, buyerId);
            int updated = jdbc.update("UPDATE sandbox_alipay_payment SET status='PAID',trade_no=? "
                    + "WHERE order_id=? AND status='PENDING'", response.getTradeNo(), orderId);
            if (updated != 1) throw new IllegalStateException("支付状态已变化，请重新查询");
            return Map.of("paid", true, "sandbox", true);
        } catch (AlipayApiException e) {
            log.warn("沙箱查单异常 orderId={} code={}", orderId, e.getErrCode());
            throw new IllegalStateException("支付宝沙箱服务暂不可用");
        }
    }
}
