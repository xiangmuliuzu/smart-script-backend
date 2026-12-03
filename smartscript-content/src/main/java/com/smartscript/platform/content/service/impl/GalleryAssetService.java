package com.smartscript.platform.content.service.impl;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 用户端读取管理端通用图库（sys_gallery_image）的免费素材。
 *
 * 只暴露 type=character 的人物三视图素材；素材整图由创作者端前端拆成三视角使用，
 * 本服务不产生任何 AI 调用、不扣积分。
 */
@Service
public class GalleryAssetService
{
    private static final Set<String> STYLES = Set.of("2d", "3d_anime", "photorealistic", "semi_realistic");

    private final JdbcTemplate jdbc;

    public GalleryAssetService(JdbcTemplate jdbc)
    {
        this.jdbc = jdbc;
    }

    public List<Map<String, Object>> listCharacterAssets(String style, String keyword, int pageNum, int pageSize)
    {        if (style != null && !style.isBlank() && !STYLES.contains(style))
        {
            throw new IllegalArgumentException("图片风格不正确");
        }
        StringBuilder where = new StringBuilder(" WHERE type = 'character'");
        List<Object> args = new ArrayList<>();
        if (keyword != null && !keyword.isBlank())
        {
            where.append(" AND name LIKE CONCAT('%', ?, '%')");
            args.add(keyword.trim());
        }
        if (style != null && !style.isBlank())
        {
            where.append(" AND style = ?");
            args.add(style);
        }
        int limit = Math.max(1, Math.min(pageSize, 100));
        int offset = Math.max(0, pageNum - 1) * limit;
        args.add(limit);
        args.add(offset);
        return jdbc.queryForList("SELECT id, name, style, image_url AS imageUrl FROM sys_gallery_image"
                + where + " ORDER BY id DESC LIMIT ? OFFSET ?", args.toArray());
    }

    /** 用户端可选画风列表（仅启用，按 sort 升序）。 */
    public List<Map<String, Object>> listEnabledStyles()
    {
        return jdbc.queryForList("SELECT style_id AS styleId, style_name AS styleName FROM sys_ai_image_style"
                + " WHERE status = '0' ORDER BY sort, style_id");
    }

    /** 指定画风的提示词组；画风不存在或未启用返回空列表，由用户端回落内置默认。 */
    public List<Map<String, Object>> listStylePrompts(long styleId)
    {
        Integer enabled = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_ai_image_style WHERE style_id = ? AND status = '0'",
                Integer.class, styleId);
        if (enabled == null || enabled == 0)
        {
            return List.of();
        }
        return jdbc.queryForList("SELECT prompt_key AS promptKey, content FROM sys_ai_image_style_prompt"
                + " WHERE style_id = ?", styleId);
    }
}
