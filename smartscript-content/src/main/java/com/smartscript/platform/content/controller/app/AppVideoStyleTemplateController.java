package com.smartscript.platform.content.controller.app;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.smartscript.platform.api.AppApiResponse;
import com.smartscript.platform.content.exception.AppUserWorkUnauthorizedException;
import com.smartscript.platform.identity.IdentityProvider;

/**
 * 生成视频的风格提示词模板（管理端维护，仅启用项）。
 *
 * 用户端与 APP 读取此列表作为风格选项；接口不可用或返回空时由客户端回落内置模板。
 */
@RestController
@PreAuthorize("@contentAuthorAccess.allowed()")
@RequestMapping("/api/v1/content/videos/style-templates")
public class AppVideoStyleTemplateController
{
    private final JdbcTemplate jdbc;
    private final IdentityProvider identityProvider;

    public AppVideoStyleTemplateController(JdbcTemplate jdbc, IdentityProvider identityProvider)
    {
        this.jdbc = jdbc;
        this.identityProvider = identityProvider;
    }

    @GetMapping
    public AppApiResponse<List<Map<String, Object>>> list()
    {
        if (identityProvider.currentUserId() == null)
        {
            throw new AppUserWorkUnauthorizedException();
        }
        return AppApiResponse.ok(jdbc.queryForList(
                "SELECT template_id AS templateId, template_name AS templateName, summary, prompt"
                + " FROM sys_video_style_template WHERE status = '0' ORDER BY sort, template_id"));
    }
}
