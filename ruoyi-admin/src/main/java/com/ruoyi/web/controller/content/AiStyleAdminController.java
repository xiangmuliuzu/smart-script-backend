package com.ruoyi.web.controller.content;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;

/**
 * 管理端「生图画风」维护：画风本体 + 每画风一组 ai.image.* 提示词。
 * 用户端三视图生成按画风取词，未配置的 key 回落内置默认提示词。
 */
@RestController
@RequestMapping("/api/v1/admin/content/ai-style")
public class AiStyleAdminController extends BaseController
{
    /** 允许维护的提示词 key（人物/物品三视图链路的六个键）。 */
    public static final Set<String> PROMPT_KEYS = Set.of(
            "ai.image.character_front", "ai.image.character_ref", "ai.image.character_negative",
            "ai.image.item_front", "ai.image.item_ref", "ai.image.item_negative");

    private final JdbcTemplate jdbc;

    public AiStyleAdminController(JdbcTemplate jdbc)
    {
        this.jdbc = jdbc;
    }

    @PreAuthorize("@ss.hasPermi('content:aiStyle:list')")
    @GetMapping("/list")
    public AjaxResult list(@RequestParam(required = false) String name)
    {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (name != null && !name.isBlank())
        {
            where.append(" AND s.style_name LIKE CONCAT('%', ?, '%')");
            args.add(name.trim());
        }
        return AjaxResult.success(jdbc.queryForList(
                "SELECT s.style_id AS styleId, s.style_name AS styleName, s.status, s.sort, s.remark,"
                + " s.update_by AS updateBy, s.update_time AS updateTime,"
                + " (SELECT COUNT(*) FROM sys_ai_image_style_prompt p WHERE p.style_id = s.style_id) AS promptCount"
                + " FROM sys_ai_image_style s" + where + " ORDER BY s.sort, s.style_id", args.toArray()));
    }

    @PreAuthorize("@ss.hasPermi('content:aiStyle:list')")
    @GetMapping("/{styleId}/prompts")
    public AjaxResult prompts(@PathVariable long styleId)
    {
        requireStyle(styleId);
        return AjaxResult.success(jdbc.queryForList(
                "SELECT prompt_key AS promptKey, content FROM sys_ai_image_style_prompt WHERE style_id = ?", styleId));
    }

    public static class StyleRequest
    {
        private String styleName;
        private String status;
        private Integer sort;
        private String remark;
        /** promptKey -> content；空串表示删除该 key（回落内置默认）。 */
        private Map<String, String> prompts;
        public String getStyleName() { return styleName; }
        public void setStyleName(String v) { styleName = v; }
        public String getStatus() { return status; }
        public void setStatus(String v) { status = v; }
        public Integer getSort() { return sort; }
        public void setSort(Integer v) { sort = v; }
        public String getRemark() { return remark; }
        public void setRemark(String v) { remark = v; }
        public Map<String, String> getPrompts() { return prompts; }
        public void setPrompts(Map<String, String> v) { prompts = v; }
    }

    @PreAuthorize("@ss.hasPermi('content:aiStyle:add')")
    @Log(title = "生图画风", businessType = BusinessType.INSERT)
    @PostMapping
    public AjaxResult add(@RequestBody StyleRequest request)
    {
        String error = validate(request, false);
        if (error != null) return AjaxResult.error(error);
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM sys_ai_image_style WHERE style_name = ?",
                Integer.class, request.styleName.trim());
        if (exists != null && exists > 0) return AjaxResult.error("画风名称已存在");
        jdbc.update("INSERT INTO sys_ai_image_style(style_name,status,sort,remark,create_by,create_time,update_by,update_time) "
                + "VALUES(?,?,?,?,?,NOW(),?,NOW())",
                request.styleName.trim(), defaultStatus(request), defaultSort(request), safeRemark(request),
                getUsername(), getUsername());
        Integer styleId = jdbc.queryForObject("SELECT style_id FROM sys_ai_image_style WHERE style_name = ?",
                Integer.class, request.styleName.trim());
        savePrompts(styleId.longValue(), request.prompts);
        return AjaxResult.success(styleId);
    }

    @PreAuthorize("@ss.hasPermi('content:aiStyle:edit')")
    @Log(title = "生图画风", businessType = BusinessType.UPDATE)
    @PutMapping("/{styleId}")
    public AjaxResult edit(@PathVariable long styleId, @RequestBody StyleRequest request)
    {
        String error = validate(request, true);
        if (error != null) return AjaxResult.error(error);
        requireStyle(styleId);
        Integer dup = jdbc.queryForObject("SELECT COUNT(*) FROM sys_ai_image_style WHERE style_name = ? AND style_id <> ?",
                Integer.class, request.styleName.trim(), styleId);
        if (dup != null && dup > 0) return AjaxResult.error("画风名称已存在");
        jdbc.update("UPDATE sys_ai_image_style SET style_name=?,status=?,sort=?,remark=?,update_by=?,update_time=NOW() "
                + "WHERE style_id=?",
                request.styleName.trim(), defaultStatus(request), defaultSort(request), safeRemark(request),
                getUsername(), styleId);
        savePrompts(styleId, request.prompts);
        return AjaxResult.success();
    }

    @PreAuthorize("@ss.hasPermi('content:aiStyle:remove')")
    @Log(title = "生图画风", businessType = BusinessType.DELETE)
    @DeleteMapping("/{styleId}")
    public AjaxResult remove(@PathVariable long styleId)
    {
        jdbc.update("DELETE FROM sys_ai_image_style_prompt WHERE style_id = ?", styleId);
        return toAjax(jdbc.update("DELETE FROM sys_ai_image_style WHERE style_id = ?", styleId));
    }

    private void savePrompts(long styleId, Map<String, String> prompts)
    {
        if (prompts == null) return;
        for (Map.Entry<String, String> entry : prompts.entrySet())
        {
            String key = entry.getKey();
            if (key == null || !PROMPT_KEYS.contains(key)) continue;
            String content = entry.getValue() == null ? "" : entry.getValue().trim();
            if (content.isEmpty())
            {
                jdbc.update("DELETE FROM sys_ai_image_style_prompt WHERE style_id = ? AND prompt_key = ?", styleId, key);
                continue;
            }
            if (content.length() > 20000) throw new IllegalArgumentException("提示词不能超过 20000 字：" + key);
            int updated = jdbc.update("UPDATE sys_ai_image_style_prompt SET content = ? WHERE style_id = ? AND prompt_key = ?",
                    content, styleId, key);
            if (updated == 0)
            {
                jdbc.update("INSERT INTO sys_ai_image_style_prompt(style_id, prompt_key, content) VALUES(?,?,?)",
                        styleId, key, content);
            }
        }
    }

    private void requireStyle(long styleId)
    {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM sys_ai_image_style WHERE style_id = ?",
                Integer.class, styleId);
        if (count == null || count == 0) throw new IllegalArgumentException("画风不存在");
    }

    private static String validate(StyleRequest request, boolean edit)
    {
        if (request.styleName == null || request.styleName.isBlank() || request.styleName.trim().length() > 50)
            return "画风名称须为1至50个字符";
        if (request.status != null && !request.status.isBlank() && !"0".equals(request.status) && !"1".equals(request.status))
            return "状态不正确";
        if (request.sort != null && (request.sort < 0 || request.sort > 9999)) return "排序须为0至9999";
        if (request.remark != null && request.remark.length() > 255) return "备注不能超过255个字符";
        return null;
    }

    private static String defaultStatus(StyleRequest request) { return request.status == null || request.status.isBlank() ? "0" : request.status; }
    private static int defaultSort(StyleRequest request) { return request.sort == null ? 0 : request.sort; }
    private static String safeRemark(StyleRequest request) { return request.remark == null ? "" : request.remark.trim(); }
}
