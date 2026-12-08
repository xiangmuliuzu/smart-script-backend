package com.smartscript.platform.user.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import com.smartscript.platform.user.domain.AppUserRecord;
import com.smartscript.platform.user.dto.UserProfileDto;
import com.smartscript.platform.user.mapper.AppUserCenterMapper;
import com.smartscript.platform.user.mapper.AppUserMapper;

/**
 * A4 用户中心资料增量（开发文档 §4.3）：
 * 注册时间时区标注、账号状态原始代码。
 */
class AppUserProfileExtensionTest
{
    private final AppUserMapper userMapper = Mockito.mock(AppUserMapper.class);
    private final AppUserCenterMapper centerMapper = Mockito.mock(AppUserCenterMapper.class);
    private final AppUserProfileService service = new AppUserProfileService(userMapper, centerMapper);

    private AppUserRecord appUser(long id)
    {
        AppUserRecord u = new AppUserRecord();
        u.setUserId(id);
        u.setUserName("app_user_" + id);
        u.setNickName("用户" + id);
        u.setUserType("01");
        u.setStatus("0");
        u.setDelFlag("0");
        return u;
    }

    // ---------------- 注册时间 ----------------

    @Test
    void registeredAtIsIso8601WithGmt8Offset()
    {
        // 数据库墙钟值按 serverTimezone=GMT+8 解释，输出带 +08:00 偏移
        assertEquals("2026-09-30T10:00:00+08:00",
                AppUserProfileService.formatRegisteredAt(LocalDateTime.of(2026, 9, 30, 10, 0, 0)));
    }

    @Test
    void registeredAtNullForMissingHistoricalValue()
    {
        // 历史缺失值返回 null（前端显示「—」），不拼接伪时区
        assertNull(AppUserProfileService.formatRegisteredAt(null));
        AppUserRecord user = appUser(1L);
        user.setCreateTime(LocalDateTime.of(2026, 1, 2, 8, 30, 0));
        when(userMapper.selectById(1L)).thenReturn(user);
        assertEquals("2026-01-02T08:30:00+08:00", service.getProfile(1L).getRegisteredAt());
    }

    // ---------------- 账号状态 ----------------

    @Test
    void accountStatusIsRawCode()
    {
        // 返回 sys_user.status 原始代码，未知值由前端显示「状态未知」
        AppUserRecord user = appUser(2L);
        user.setStatus("0");
        when(userMapper.selectById(2L)).thenReturn(user);
        assertEquals("0", service.getProfile(2L).getAccountStatus());
    }
}
