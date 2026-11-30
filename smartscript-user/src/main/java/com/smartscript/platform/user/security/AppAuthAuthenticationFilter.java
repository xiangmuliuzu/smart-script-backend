package com.smartscript.platform.user.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartscript.platform.user.constant.AppAuthErrorCodes;
import com.smartscript.platform.api.AppApiResponse;
import com.smartscript.platform.user.exception.AppAuthException;
import com.ruoyi.framework.security.handle.AuthenticationFailureAuditor;

/**
 * Validates App Access Tokens for App credential-domain endpoints.
 * PC tokens fail domain checks and never establish App identity.
 *
 * A5：本过滤器所在的链已覆盖 /api/v1/auth、/api/v1/users、/api/v1/messages、
 * /api/v1/feedback。凡是进入本链、且不是公开端点的请求都必须先建立 App 身份，
 * 因此判定必须以「是否公开」为准，而不是逐个列举私有路径——
 * 逐个列举会在新增用户中心接口时漏配，使请求没有身份并被 401 拒绝。
 */
public class AppAuthAuthenticationFilter extends OncePerRequestFilter
{
    private final AppRuoYiSessionService accessTokenService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 过滤器链层 401 审计回调（H9-LOG-04 残余，第 11 批）。可为 null（单测/未装配时）。
     * 本过滤器直接短路写响应，不进入 MVC，故必须在此处回调审计。
     */
    private final AuthenticationFailureAuditor authFailureAuditor;
    private final SecurityContextRepository securityContextRepository;

    /**
     * 完全公开端点（与 AppAuthSecurityConfig 的 permitAll 规则一致）：
     * 这些路径本来就不接受 App Token，过滤器不为其解析身份。
     */
    private static final String[] PUBLIC_PATHS = {
            "/auth/sms/send",
            "/auth/email/send",
            "/trade/alipay/sandbox/notify",
            "/open/copyright/third-party",
            "/auth/login",
            "/auth/captchaImage",
            "/auth/sms/login",
            "/auth/password/login",
            "/auth/password/reset",
            "/auth/register",
            "/auth/agreements",
            // App 版本检查：冷启动登录前就要拿到版本信息，匿名可达。
            "/app/version",
            // 扫码登录：PC 登录页出码与轮询在拿到任何身份之前发生，必须匿名可达；
            // 扫码 / 确认 / 取消不在此列，仍按需要 App 身份处理。
            "/auth/qr/create",
            "/auth/qr/poll",
            "/auth/qr/abort",
            "/pc-auth/login",
            // 运维端忘记密码：两个 POST 匿名可达，前缀匹配同时覆盖 sms/send 与 password/reset。
            "/pc-auth/admin",
    };

    /**
     * 「可匿名但可带身份」的端点（A6 起引入）。
     *
     * 与 {@link #PUBLIC_PATHS} 的区别：这些接口**不要求** App Token，但客户端若带了
     * 合法 Token，就必须建立身份（否则已登录用户在公开接口上会退化为游客，
     * 无法获得个性化结果）。因此它们不跳过过滤器，而是「有 Token 就解析，
     * 无 Token 则按游客继续」。
     */
    private static final String[] OPTIONAL_IDENTITY_PATHS = {
            // 业务模块（B/C/D/E）的公开接口
            // B 模块书城浏览主链路（第一批）：Banner / 分类页导航 / 标签 / 作品列表与详情 / 榜单。
            // 均为只读公开接口，游客可读；已登录用户带 Token 时仍建立身份，便于后续按身份返回个性化字段。
            "/content/banners",
            "/content/categories/nav",
            "/content/tags",
            "/content/works",
            "/content/rankings",
            // B 模块试读链路（第二批）：章节目录落在 /content/works/** 内，
            // 章节正文为独立路径 /content/chapters/{chapterId}，必须在此登记，
            // 否则过滤器会先于授权规则按「需要身份」拒绝（401），permitAll 规则永远不生效。
            "/content/chapters",
            // B 模块外部视频浏览（APP 2.8）：信息流 / 外部视频详情与找同款 / 剧集详情。
            // 剧集列表落在 /content/works/**（上面已登记），此处补信息流、外部视频与剧集详情。
            // 注意：/content/episodes 也会覆盖 /content/episodes/{id}/progress（需登录），
            // 但该路径未在 permitAll 中登记，授权层仍按 authenticated 拒绝（401），不受影响。
            "/content/drama-feed",
            "/content/external-dramas",
            "/content/episodes",
            // 预置动漫头像：读者详情直接引用图片地址，游客必须可读；
            // 与 AppAuthSecurityConfig 的 GET permitAll 规则成对登记。
            "/content/avatar-presets",
            // 任务广场游客可逛：整段前缀登记为「可匿名但可带身份」，与 /content/episodes 同一取向——
            // 未在 permitAll 中登记的子路径（发布、接单、延时、源剧本、我的任务等）仍由授权层按
            // authenticated 拒绝并走 AppAuthEntryPoint 返回 401，不会因这里放宽而泄露数据。
            // 游客能看到的详情范围与字段由 AppTradeDemandController 按「open + 已托管」二次收口。
            "/trade/demand",
    };

    public AppAuthAuthenticationFilter(AppRuoYiSessionService accessTokenService)
    {
        this(accessTokenService, null);
    }

    public AppAuthAuthenticationFilter(AppRuoYiSessionService accessTokenService, AuthenticationFailureAuditor authFailureAuditor)
    {
        this(accessTokenService, authFailureAuditor, new RequestAttributeSecurityContextRepository());
    }

    public AppAuthAuthenticationFilter(AppRuoYiSessionService accessTokenService, AuthenticationFailureAuditor authFailureAuditor,
            SecurityContextRepository securityContextRepository)
    {
        this.accessTokenService = accessTokenService;
        this.authFailureAuditor = authFailureAuditor;
        this.securityContextRepository = securityContextRepository;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException
    {
        String uri = request.getRequestURI();
        // 开屏请求不依赖登录态，旧 Token 也不应阻止展示；其余广告接口仍需身份。
        boolean publicSplash = "GET".equals(request.getMethod()) && "/api/v1/ad/splash".equals(uri);
        if (publicSplash || !requiresAppIdentity(uri))
        {
            filterChain.doFilter(request, response);
            return;
        }
        Authentication existing = SecurityContextHolder.getContext().getAuthentication();
        if (existing instanceof AppIdentityContext)
        {
            filterChain.doFilter(request, response);
            return;
        }
        String header = request.getHeader("Authorization");
        boolean optional = allowsOptionalIdentity(uri);
        if (header == null || !header.startsWith("Bearer "))
        {
            if (optional)
            {
                // 公开接口未带 Token：按游客继续，由业务层返回游客视角的数据
                filterChain.doFilter(request, response);
                return;
            }
            writeError(request, response, AppAuthErrorCodes.UNAUTHORIZED, "登录状态已过期，请重新登录");
            return;
        }
        String token = header.substring(7).trim();
        try
        {
            AppIdentityContext identity = accessTokenService.parseAndValidate(token);
            SecurityContextHolder.getContext().setAuthentication(identity);
            securityContextRepository.saveContext(SecurityContextHolder.getContext(), request, response);
            filterChain.doFilter(request, response);
        }
        catch (AppAuthException e)
        {
            writeError(request, response, e.getCode(), e.getMessage());
        }
    }

    /**
     * 是否允许「带 Token 则解析、无 Token 则按游客继续」。
     */
    static boolean allowsOptionalIdentity(String uri)
    {
        String path = normalize(uri);
        if (path == null || path.isEmpty())
        {
            return false;
        }
        for (String optionalPath : OPTIONAL_IDENTITY_PATHS)
        {
            if (path.equals(optionalPath) || path.startsWith(optionalPath + "/"))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * 是否需要先建立 App 身份：App 凭证域内且非公开端点。
     *
     * 保守取向：无法判定的路径按「需要身份」处理。宁可让未带 Token 的请求得到 401，
     * 也不能让私有接口在无身份的情况下进入业务层。
     */
    static boolean requiresAppIdentity(String uri)
    {
        String path = normalize(uri);
        if (path == null || path.isEmpty())
        {
            return false;
        }
        for (String publicPath : PUBLIC_PATHS)
        {
            if (path.equals(publicPath) || path.startsWith(publicPath + "/"))
            {
                return false;
            }
        }
        return true;
    }

    private static String normalize(String uri)
    {
        if (uri == null)
        {
            return null;
        }
        return uri.startsWith("/api/v1") ? uri.substring("/api/v1".length()) : uri;
    }

    private void writeError(HttpServletRequest request, HttpServletResponse response, int code, String message) throws IOException
    {
        int status = code == AppAuthErrorCodes.ACCOUNT_DISABLED || code == AppAuthErrorCodes.DOMAIN_OR_PERMISSION
                ? 403
                : 401;
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        Object body = request.getRequestURI().startsWith("/api/v1/auth/")
                ? com.ruoyi.common.core.domain.AjaxResult.error(code, message)
                : AppApiResponse.fail(code, message);
        response.getWriter().write(objectMapper.writeValueAsString(body));
        // 响应写完之后才回调审计；回调只读请求、不得改动响应（见 AuthenticationFailureAuditor 约定）。
        // 第 15 批：403（凭证域不符/账号禁用）按事件类型携带 reason，由审计器落一条可定位的安全事件。
        if (authFailureAuditor != null)
        {
            authFailureAuditor.record(request, AuthenticationFailureAuditor.DOMAIN_APP, status, auditReason(code));
        }
    }

    /**
     * 把 App 业务错误码映射为审计事件类型标记；401 类不携带（沿用第 11 批 401 口径）。
     */
    static String auditReason(int code)
    {
        if (code == AppAuthErrorCodes.DOMAIN_OR_PERMISSION)
        {
            return AuthenticationFailureAuditor.REASON_DOMAIN_OR_PERMISSION;
        }
        if (code == AppAuthErrorCodes.ACCOUNT_DISABLED)
        {
            return AuthenticationFailureAuditor.REASON_ACCOUNT_DISABLED;
        }
        return null;
    }
}
