package com.smartscript.platform.content.service.impl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 用户端读取管理端通用图库（sys_gallery_group）的免费素材。
 *
 * 素材按「人物三视图一组」建模：每组含 front/side/back 三张独立图，
 * 只暴露三视角齐全的组；创作者端整组选用，不再拆拼图。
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

    public Map<String, Object> listCharacterAssets(String style, String keyword, int pageNum, int pageSize)
    {
        if (style != null && !style.isBlank() && !STYLES.contains(style))
        {
            throw new IllegalArgumentException("图片风格不正确");
        }
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (keyword != null && !keyword.isBlank())
        {
            where.append(" AND g.name LIKE CONCAT('%', ?, '%')");
            args.add(keyword.trim());
        }
        if (style != null && !style.isBlank())
        {
            where.append(" AND g.style = ?");
            args.add(style);
        }
        int limit = Math.max(1, Math.min(pageSize, 100));
        int curPage = Math.max(1, pageNum);
        int offset = (curPage - 1) * limit;
        String from = " FROM sys_gallery_group g JOIN sys_gallery_group_view v ON v.group_id = g.id" + where;
        // 总数须与列表同口径：只统计三视角齐全的组，否则残缺组会虚报页数。
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM (SELECT g.id" + from
                        + " GROUP BY g.id, g.name, g.style HAVING COUNT(DISTINCT v.angle) = 3) t",
                Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(limit);
        pageArgs.add(offset);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT g.id, g.name, g.style" + from + " GROUP BY g.id, g.name, g.style"
                        + " HAVING COUNT(DISTINCT v.angle) = 3 ORDER BY g.id DESC LIMIT ? OFFSET ?",
                pageArgs.toArray());
        if (!rows.isEmpty())
        {
            List<Object> groupIds = new ArrayList<>(rows.size());
            for (Map<String, Object> row : rows)
            {
                if (row.get("id") != null)
                {
                    groupIds.add(row.get("id"));
                }
            }
            Map<Long, Map<String, Object>> viewsByGroup = new HashMap<>();
            if (!groupIds.isEmpty())
            {
                String placeholders = String.join(",", Collections.nCopies(groupIds.size(), "?"));
                jdbc.query("SELECT group_id, angle, image_url FROM sys_gallery_group_view WHERE group_id IN (" + placeholders + ")",
                        rs -> {
                            long gid = rs.getLong("group_id");
                            viewsByGroup.computeIfAbsent(gid, k -> new LinkedHashMap<>())
                                    .put(rs.getString("angle"), rs.getString("image_url"));
                        },
                        groupIds.toArray());
            }
            for (Map<String, Object> row : rows)
            {
                Object idObj = row.get("id");
                Map<String, Object> views = idObj instanceof Number
                        ? viewsByGroup.getOrDefault(((Number) idObj).longValue(), new LinkedHashMap<>())
                        : new LinkedHashMap<>();
                row.put("views", views);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("list", rows);
        result.put("total", total == null ? 0 : total);
        result.put("page", curPage);
        result.put("pageSize", limit);
        return result;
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
