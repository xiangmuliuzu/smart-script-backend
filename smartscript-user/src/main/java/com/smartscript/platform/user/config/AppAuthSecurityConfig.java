package com.smartscript.platform.user.config;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import com.ruoyi.framework.security.handle.AuthenticationFailureAuditor;
import com.smartscript.platform.user.security.AppRuoYiSessionService;
import com.smartscript.platform.user.security.AppAuthAuthenticationFilter;
import com.smartscript.platform.user.security.AppAuthEntryPoint;

/**
 * Dedicated App credential-domain filter chain for the App-only API surface.
 *
 * A3 只覆盖 /api/v1/auth/**；A5 把 App 用户中心并入同一凭证域：
 *   /api/v1/users/**    资料、实名、账号安全（含换绑手机号）、通知偏好
 *   /api/v1/messages/** 消息中心
 *   /api/v1/feedback/** 意见反馈
 *   /api/v1/pc-auth/**  PC 统一登录（仅 POST /login 公开；01/02/03 从这里拿 App 域令牌）
 *
 * 边界不变：PC 管理接口（/api/v1/admin/**）与若依原生接口仍走若依过滤链，
 * 因此 App Token 访问管理端仍被拒绝，PC Token 访问 App 私有接口也不被本链接受。
 */
@Configuration
public class AppAuthSecurityConfig
{
    /**
     * 过滤器链层 401 审计回调（H9-LOG-04 残余，第 11 批）。可选注入：
     * 未装配时过滤器仍正常拒绝，只是不写审计行。
     */
    @Autowired(required = false)
    private AuthenticationFailureAuditor authenticationFailureAuditor;

    /**
     * App 凭证域覆盖的路径前缀；本链之外的前缀一律 denyAll。
     *
     * A6 起纳入 /api/v1/content/**：业务模块（B/C/D/E）的接口需要按 App 凭证域鉴权，
     * 其中公开接口在过滤器白名单中登记（游客可读），私有接口默认需要 App 身份。
     */
    static final String[] APP_PATH_PREFIXES = {
            "/api/v1/auth/**", "/api/v1/users/**", "/api/v1/messages/**", "/api/v1/feedback/**",
            "/api/v1/content/**", "/api/v1/pc-auth/**", "/api/v1/announcements/**",
            "/api/v1/trade/**", "/api/v1/welfare/**", "/api/v1/ad/**", "/api/v1/ai/**",
            "/api/v1/open/**", "/api/v1/app/**"
    };

    @Bean
    @Order(100)
    public SecurityFilterChain appAuthFilterChain(HttpSecurity http,
            AppRuoYiSessionService accessTokenService,
            AppAuthEntryPoint appAuthEntryPoint) throws Exception
    {
        // 仅保存在本次请求属性中，让异步派发继续使用已认证身份；不创建 HTTP session。
        RequestAttributeSecurityContextRepository securityContextRepository = new RequestAttributeSecurityContextRepository();
        AppAuthAuthenticationFilter appFilter = new AppAuthAuthenticationFilter(accessTokenService, authenticationFailureAuditor, securityContextRepository);
        http.securityMatcher(APP_PATH_PREFIXES)
                .csrf(csrf -> csrf.disable())
                .securityContext(context -> context.securityContextRepository(securityContextRepository))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex.authenticationEntryPoint(appAuthEntryPoint))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/auth/sms/send",
                                "/api/v1/auth/email/send",
                                "/api/v1/auth/login",
                                "/api/v1/auth/sms/login",
                                "/api/v1/auth/password/login",
                                "/api/v1/auth/password/reset",
                                "/api/v1/auth/register",
                                "/api/v1/pc-auth/login").permitAll()
                        // 扫码登录：登录页尚无身份，出码与轮询必须匿名可达；
                        // 扫码 / 确认 / 取消仍要求 App 身份（下面 authenticated() 覆盖）。
                        // 两条路径必须与 AppAuthAuthenticationFilter.PUBLIC_PATHS 同步登记，
                        // 否则过滤器会先按「需要身份」返回 401。
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/auth/qr/create",
                                "/api/v1/auth/qr/poll",
                                "/api/v1/auth/qr/abort").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/trade/alipay/sandbox/notify").permitAll()
                        // 版权第三方代理回调（国版补正/结果消息）
                        .requestMatchers(HttpMethod.POST, "/api/v1/open/copyright/third-party/messages").permitAll()
                        // 运维端忘记密码（A 模块）：匿名可达，只处理 user_type='00' 账号，
                        // 验证码复用 App 域 SmsCodeService（scene=RESET_PASSWORD）。
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/pc-auth/admin/sms/send",
                                "/api/v1/pc-auth/admin/password/reset").permitAll()
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/auth/captchaImage",
                                "/api/v1/auth/agreements").permitAll()
                        // 开屏素材在登录及会话恢复之前获取，仅公开此只读接口。
                        .requestMatchers(HttpMethod.GET, "/api/v1/ad/splash").permitAll()
                        // App 版本检查：冷启动时先于登录发生，必须匿名可达（只读，无敏感数据）。
                        .requestMatchers(HttpMethod.GET, "/api/v1/app/version").permitAll()
                        // B 模块上传与创作私有 GET（2.9.5~2.9.9）：必须声明在 /works/** 白名单之前，
                        // 否则会被下面的游客 GET 规则误放为可匿名访问（Spring Security 首匹配优先）
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/content/works/drafts",
                                "/api/v1/content/works/versions/**",
                                "/api/v1/content/works/*/review-status",
                                "/api/v1/content/works/*/versions").authenticated()
                        // B 模块读者评分态（GET /works/{id}/rating）：需登录（回显「我的评分」），
                        // 同样必须声明在 /works/** 游客白名单之前，否则会被误放为可匿名访问
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/content/works/*/rating").authenticated()
                        // A6/B 业务模块公开接口：游客可读（无需 App Token）
                        // B 模块书城浏览主链路（第一批）：Banner / 分类页导航 / 标签 / 作品列表 / 作品详情 / 榜单
                        // B 模块试读链路（第二批）：作品章节目录落在 /works/** 内，章节正文单列
                        // B 模块外部视频浏览（APP 2.8）：信息流 / 外部视频详情与找同款 / 剧集列表与详情
                        //   - /works/** 与 /episodes/* 均为「单段/GET-only」白名单：
                        //     /episodes/* 只匹配 /episodes/{id}，不会误放 /episodes/{id}/progress（两段，需登录）；
                        //     /works/** 是 GET-only，不会误放 POST/DELETE /works/{id}/subscribe（需登录）。
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/content/banners",
                                "/api/v1/content/categories/nav",
                                "/api/v1/content/tags",
                                "/api/v1/content/works",
                                "/api/v1/content/works/**",
                                "/api/v1/content/chapters",
                                "/api/v1/content/chapters/**",
                                "/api/v1/content/rankings",
                                "/api/v1/content/drama-feed",
                                "/api/v1/content/external-dramas/**",
                                // 预置动漫头像：读者详情直接引用图片地址，必须匿名可读
                                "/api/v1/content/avatar-presets",
                                "/api/v1/content/avatar-presets/**",
                                "/api/v1/content/episodes/*").permitAll()
                        // 任务广场访客只读：可接单列表、聚合统计与任务详情。
                        // 详情用 {demandId:\d+} 限定单段数字路径，避免 * 把 source-script 等具名端点一起放过；
                        // 验收轮次（/{id}/stages）不在白名单内，App 对游客不发起该请求，接单/报价仍要求登录。
                        // 游客可见范围与字段裁剪在 Controller 内二次收口（只放 open+已托管，剥敏感字段）。
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/trade/demand/list",
                                "/api/v1/trade/demand/stats",
                                "/api/v1/trade/demand/{demandId:\\d+}").permitAll()
                        // App 用户中心 / 消息 / 反馈 / 业务模块私有接口：全部要求 App Access Token
                        .requestMatchers("/api/v1/auth/**", "/api/v1/users/**",
                                "/api/v1/messages/**", "/api/v1/feedback/**",
                                "/api/v1/content/**", "/api/v1/announcements/**",
                                "/api/v1/trade/**", "/api/v1/welfare/**",
                                "/api/v1/ad/**", "/api/v1/ai/**", "/api/v1/app/**").authenticated()
                        .anyRequest().denyAll())
                .addFilterBefore(appFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}

