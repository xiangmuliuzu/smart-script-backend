package com.smartscript.platform.user.security;

import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.core.redis.RedisCache;
import com.ruoyi.framework.security.context.AuthenticationContextHolder;
import com.ruoyi.framework.web.service.LoginSessionRegistry;
import com.ruoyi.framework.web.service.SysLoginService;
import com.ruoyi.framework.web.service.TokenService;
import com.smartscript.platform.user.config.AppAuthProperties;
import com.smartscript.platform.user.constant.AppAuthErrorCodes;
import com.smartscript.platform.user.domain.AppUserRecord;
import com.smartscript.platform.user.exception.AppAuthException;
import com.smartscript.platform.user.mapper.AppUserMapper;
import com.smartscript.platform.user.util.AppHashes;

/** App account adapter over the shared RuoYi AuthenticationManager/TokenService. */
@Service
public class AppRuoYiSessionService
{
    public static final String DOMAIN = "app";
    static final String IDENTITY_CACHE_KEY_PREFIX = "app:identity:v1:";
    static final int IDENTITY_CACHE_TTL_SECONDS = 60;
    private static final Logger log = LoggerFactory.getLogger(AppRuoYiSessionService.class);
    private final TokenService tokenService;
    private final AuthenticationManager authenticationManager;
    private final SysLoginService loginService;
    private final AppUserMapper userMapper;
    private final LoginSessionRegistry loginSessionRegistry;
    private final AppAuthProperties properties;
    private final RedisCache redisCache;

    public AppRuoYiSessionService(TokenService tokenService, AuthenticationManager authenticationManager,
            SysLoginService loginService, AppUserMapper userMapper,
            LoginSessionRegistry loginSessionRegistry, AppAuthProperties properties)
    {
        this(tokenService, authenticationManager, loginService, userMapper, loginSessionRegistry, properties, null);
    }

    @Autowired
    public AppRuoYiSessionService(TokenService tokenService, AuthenticationManager authenticationManager,
            SysLoginService loginService, AppUserMapper userMapper,
            LoginSessionRegistry loginSessionRegistry, AppAuthProperties properties,
            @Autowired(required = false) RedisCache redisCache)
    {
        this.tokenService = tokenService;
        this.authenticationManager = authenticationManager;
        this.loginService = loginService;
        this.userMapper = userMapper;
        this.loginSessionRegistry = loginSessionRegistry;
        this.properties = properties;
        this.redisCache = redisCache;
    }

    public void authenticate(AppUserRecord user, String password, String code, String uuid)
    {
        requireAppAccount(user);
        if (password == null || password.length() < com.ruoyi.common.constant.UserConstants.PASSWORD_MIN_LENGTH || password.length() > 64
                || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72)
        {
            throw new AppAuthException(AppAuthErrorCodes.PARAM, 400, "用户不存在/密码错误");
        }
        var credentials = new UsernamePasswordAuthenticationToken(user.getUserName(), password);
        try
        {
            loginService.validateCaptcha(user.getUserName(), code, uuid);
            loginService.validateLoginIp(user.getUserName());
            AuthenticationContextHolder.setContext(credentials);
            var result = authenticationManager.authenticate(credentials);
            if (!(result.getPrincipal() instanceof LoginUser loginUser)
                    || !DOMAIN.equals(loginUser.getCredentialDomain())
                    || !user.getUserId().equals(loginUser.getUserId()))
            {
                throw new AppAuthException(AppAuthErrorCodes.DOMAIN_OR_PERMISSION, 403, "暂无权限执行此操作");
            }
        }
        catch (AppAuthException e)
        {
            throw e;
        }
        catch (RuntimeException e)
        {
            if (!(e instanceof org.springframework.security.core.AuthenticationException)
                    && !(e instanceof com.ruoyi.common.exception.user.UserException)
                    && !(e instanceof com.ruoyi.common.exception.ServiceException))
            {
                throw e;
            }
            // Keep RuoYi retry-limit/captcha messages, never include credentials.
            throw new AppAuthException(AppAuthErrorCodes.PARAM, 400,
                    e instanceof org.springframework.security.authentication.BadCredentialsException
                            ? "用户不存在/密码错误" : e.getMessage());
        }
        finally
        {
            AuthenticationContextHolder.clearContext();
        }
    }

    public String issue(AppUserRecord user)
    {
        requireAppAccount(user);
        try
        {
            loginService.validateLoginIp(user.getUserName());
        }
        catch (com.ruoyi.common.exception.user.UserException e)
        {
            throw new AppAuthException(AppAuthErrorCodes.DOMAIN_OR_PERMISSION, 403, e.getMessage());
        }
        SysUser account = new SysUser();
        account.setUserId(user.getUserId());
        account.setUserName(user.getUserName());
        account.setNickName(user.getNickName());
        account.setUserType(user.getUserType());
        account.setStatus(user.getStatus());
        account.setDelFlag(user.getDelFlag());
        LoginUser loginUser = new LoginUser(user.getUserId(), null, account, Set.of());
        loginUser.setCredentialDomain(DOMAIN);
        String token = tokenService.createToken(loginUser);
        int maxDevices = properties.getMaxDevices();
        if (maxDevices > 0)
        {
            loginSessionRegistry.trimTo(DOMAIN, user.getUserId(), maxDevices, loginUser.getToken());
        }
        return token;
    }

    public AppIdentityContext parseAndValidate(String token)
    {
        LoginUser session = tokenService.getLoginUser(token);
        if (session == null)
        {
            throw new AppAuthException(AppAuthErrorCodes.UNAUTHORIZED, 401, "登录状态已过期，请重新登录");
        }
        if (!DOMAIN.equals(session.getCredentialDomain()))
        {
            throw new AppAuthException(AppAuthErrorCodes.DOMAIN_OR_PERMISSION, 403, "暂无权限执行此操作");
        }
        Long userId = session.getUserId();
        CachedIdentitySnapshot snapshot = readIdentityCache(userId);
        if (snapshot == null)
        {
            AppUserRecord user = userMapper.selectById(userId);
            requireAppAccount(user);
            String realNameStatus = userMapper.selectRealNameStatus(user.getUserId());
            snapshot = CachedIdentitySnapshot.from(user, realNameStatus);
            writeIdentityCache(userId, snapshot);
        }
        else
        {
            requireUsableSnapshot(snapshot);
        }
        tokenService.verifyToken(session);
        return new AppIdentityContext(userId, snapshot.getUserType(), snapshot.getStatus(),
                snapshot.getPhoneMasked(), snapshot.getNickName(), snapshot.getAvatar(),
                snapshot.getRealNameStatus(), null, session.getToken(), null);
    }

    /**
     * 清理指定用户的身份缓存快照；在修改用户状态/角色/资料/手机号/实名状态后调用。
     * 事务内同时在提交后再删一次，避免并发读在事务提交前把旧值重新写回缓存。
     */
    public void evictIdentityCache(Long userId)
    {
        if (userId == null || redisCache == null)
        {
            return;
        }
        deleteIdentityCacheKey(userId);
        if (TransactionSynchronizationManager.isSynchronizationActive())
        {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization()
            {
                @Override
                public void afterCommit()
                {
                    deleteIdentityCacheKey(userId);
                }
            });
        }
    }

    private void deleteIdentityCacheKey(Long userId)
    {
        try
        {
            redisCache.deleteObject(identityCacheKey(userId));
        }
        catch (RuntimeException e)
        {
            log.warn("evict app identity cache failed userId={}: {}", userId, e.getMessage());
        }
    }

    private String identityCacheKey(Long userId)
    {
        String prefix = properties == null ? null : properties.getRedisKeyPrefix();
        if (prefix != null && !prefix.isEmpty())
        {
            return (prefix.endsWith(":") ? prefix : prefix + ":") + IDENTITY_CACHE_KEY_PREFIX + userId;
        }
        return IDENTITY_CACHE_KEY_PREFIX + userId;
    }

    private CachedIdentitySnapshot readIdentityCache(Long userId)
    {
        if (userId == null || redisCache == null)
        {
            return null;
        }
        try
        {
            Object raw = redisCache.getCacheObject(identityCacheKey(userId));
            if (raw instanceof String json && !json.isEmpty())
            {
                return JSON.parseObject(json, CachedIdentitySnapshot.class);
            }
        }
        catch (RuntimeException e)
        {
            log.warn("read app identity cache failed userId={}, fallback to db: {}", userId, e.getMessage());
        }
        return null;
    }

    private void writeIdentityCache(Long userId, CachedIdentitySnapshot snapshot)
    {
        if (userId == null || redisCache == null || snapshot == null)
        {
            return;
        }
        try
        {
            redisCache.setCacheObject(identityCacheKey(userId), JSON.toJSONString(snapshot),
                    IDENTITY_CACHE_TTL_SECONDS, TimeUnit.SECONDS);
        }
        catch (RuntimeException e)
        {
            log.warn("write app identity cache failed userId={}: {}", userId, e.getMessage());
        }
    }

    private static void requireUsableSnapshot(CachedIdentitySnapshot snapshot)
    {
        if (snapshot == null || !"0".equals(snapshot.getStatus()) || !"0".equals(snapshot.getDelFlag()))
        {
            throw new AppAuthException(AppAuthErrorCodes.ACCOUNT_DISABLED, 403, "账号暂时无法使用，请联系客服或管理员");
        }
        if (snapshot.getUserType() == null || !Set.of("01", "02", "03").contains(snapshot.getUserType()))
        {
            throw new AppAuthException(AppAuthErrorCodes.DOMAIN_OR_PERMISSION, 403, "当前账号无法使用此功能");
        }
    }

    /** 缓存在 Redis 中的轻量 App 身份快照（以 JSON 字符串存储，避免 AutoType 白名单限制）。 */
    public static class CachedIdentitySnapshot
    {
        private String userType;
        private String status;
        private String delFlag;
        private String phoneMasked;
        private String nickName;
        private String avatar;
        private String realNameStatus;

        static CachedIdentitySnapshot from(AppUserRecord user, String realNameStatus)
        {
            CachedIdentitySnapshot snap = new CachedIdentitySnapshot();
            snap.userType = user.getUserType();
            snap.status = user.getStatus();
            snap.delFlag = user.getDelFlag();
            snap.phoneMasked = AppHashes.maskPhone(user.getPhonenumber());
            snap.nickName = user.getNickName();
            snap.avatar = user.getAvatar();
            snap.realNameStatus = realNameStatus == null ? "NOT_SUBMITTED" : realNameStatus;
            return snap;
        }

        public String getUserType() { return userType; }
        public void setUserType(String userType) { this.userType = userType; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public String getDelFlag() { return delFlag; }
        public void setDelFlag(String delFlag) { this.delFlag = delFlag; }
        public String getPhoneMasked() { return phoneMasked; }
        public void setPhoneMasked(String phoneMasked) { this.phoneMasked = phoneMasked; }
        public String getNickName() { return nickName; }
        public void setNickName(String nickName) { this.nickName = nickName; }
        public String getAvatar() { return avatar; }
        public void setAvatar(String avatar) { this.avatar = avatar; }
        public String getRealNameStatus() { return realNameStatus; }
        public void setRealNameStatus(String realNameStatus) { this.realNameStatus = realNameStatus; }
    }

    private static void requireAppAccount(AppUserRecord user)
    {
        if (user == null || !user.isUsable())
        {
            throw new AppAuthException(AppAuthErrorCodes.ACCOUNT_DISABLED, 403, "账号暂时无法使用，请联系客服或管理员");
        }
        if (user.getUserType() == null || !Set.of("01", "02", "03").contains(user.getUserType()))
        {
            throw new AppAuthException(AppAuthErrorCodes.DOMAIN_OR_PERMISSION, 403, "当前账号无法使用此功能");
        }
    }
}
