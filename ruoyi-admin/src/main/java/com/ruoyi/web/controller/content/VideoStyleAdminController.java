package com.ruoyi.web.controller.content;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;

/**
 * 管理端「视频风格模板」维护。
 * 用户端与 APP 生成视频时读取启用模板作为风格选项，接口不可用时回落各自内置模板。
 */
@RestController
@RequestMapping("/api/v1/admin/content/video-style")
public class VideoStyleAdminController extends BaseController
{
    private final JdbcTemplate jdbc;

    public VideoStyleAdminController(JdbcTemplate jdbc)
    {
        this.jdbc = jdbc;
    }

    @PreAuthorize("@ss.hasPermi('content:videoStyle:list')")
    @GetMapping("/list")
    public AjaxResult list(@RequestParam(required = false) String name)
    {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (name != null && !name.isBlank())
        {
            where.append(" AND template_name LIKE CONCAT('%', ?, '%')");
            args.add(name.trim());
        }
        return AjaxResult.success(jdbc.queryForList(
                "SELECT template_id AS templateId, template_name AS templateName, summary, prompt,"
                + " status, sort, remark, update_by AS updateBy, update_time AS updateTime"
                + " FROM sys_video_style_template" + where + " ORDER BY sort, template_id", args.toArray()));
    }

    public static class TemplateRequest
    {
        private String templateName;
        private String summary;
        private String prompt;
        private String status;
        private Integer sort;
        private String remark;
        public String getTemplateName() { return templateName; }
        public void setTemplateName(String v) { templateName = v; }
        public String getSummary() { return summary; }
        public void setSummary(String v) { summary = v; }
        public String getPrompt() { return prompt; }
        public void setPrompt(String v) { prompt = v; }
        public String getStatus() { return status; }
        public void setStatus(String v) { status = v; }
        public Integer getSort() { return sort; }
        public void setSort(Integer v) { sort = v; }
        public String getRemark() { return remark; }
        public void setRemark(String v) { remark = v; }
    }

    @PreAuthorize("@ss.hasPermi('content:videoStyle:add')")
    @Log(title = "视频风格模板", businessType = BusinessType.INSERT)
    @PostMapping
    public AjaxResult add(@RequestBody TemplateRequest request)
    {
        String error = validate(request);
        if (error != null) return AjaxResult.error(error);
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM sys_video_style_template WHERE template_name = ?",
                Integer.class, request.templateName.trim());
        if (exists != null && exists > 0) return AjaxResult.error("模板名称已存在");
        jdbc.update("INSERT INTO sys_video_style_template(template_name,summary,prompt,status,sort,remark,"
                + "create_by,create_time,update_by,update_time) VALUES(?,?,?,?,?,?,?,NOW(),?,NOW())",
                request.templateName.trim(), safeSummary(request), request.prompt.trim(),
                defaultStatus(request), defaultSort(request), safeRemark(request),
                getUsername(), getUsername());
        Integer templateId = jdbc.queryForObject(
                "SELECT template_id FROM sys_video_style_template WHERE template_name = ?",
                Integer.class, request.templateName.trim());
        return AjaxResult.success(templateId);
    }

    @PreAuthorize("@ss.hasPermi('content:videoStyle:edit')")
    @Log(title = "视频风格模板", businessType = BusinessType.UPDATE)
    @PutMapping("/{templateId}")
    public AjaxResult edit(@PathVariable long templateId, @RequestBody TemplateRequest request)
    {
        String error = validate(request);
        if (error != null) return AjaxResult.error(error);
        requireTemplate(templateId);
        Integer dup = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_video_style_template WHERE template_name = ? AND template_id <> ?",
                Integer.class, request.templateName.trim(), templateId);
        if (dup != null && dup > 0) return AjaxResult.error("模板名称已存在");
        jdbc.update("UPDATE sys_video_style_template SET template_name=?,summary=?,prompt=?,status=?,sort=?,"
                + "remark=?,update_by=?,update_time=NOW() WHERE template_id=?",
                request.templateName.trim(), safeSummary(request), request.prompt.trim(),
                defaultStatus(request), defaultSort(request), safeRemark(request),
                getUsername(), templateId);
        return AjaxResult.success();
    }

    @PreAuthorize("@ss.hasPermi('content:videoStyle:remove')")
    @Log(title = "视频风格模板", businessType = BusinessType.DELETE)
    @DeleteMapping("/{templateId}")
    public AjaxResult remove(@PathVariable long templateId)
    {
        return toAjax(jdbc.update("DELETE FROM sys_video_style_template WHERE template_id = ?", templateId));
    }

    private void requireTemplate(long templateId)
    {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM sys_video_style_template WHERE template_id = ?",
                Integer.class, templateId);
        if (count == null || count == 0) throw new IllegalArgumentException("模板不存在");
    }

    private static String validate(TemplateRequest request)
    {
        if (request.templateName == null || request.templateName.isBlank() || request.templateName.trim().length() > 50)
            return "模板名称须为1至50个字符";
        if (request.summary != null && request.summary.trim().length() > 200)
            return "模板简介不能超过200个字符";
        if (request.prompt == null || request.prompt.isBlank())
            return "提示词不能为空";
        if (request.prompt.trim().length() > 20000)
            return "提示词不能超过20000个字符";
        if (request.status != null && !request.status.isBlank() && !"0".equals(request.status) && !"1".equals(request.status))
            return "状态不正确";
        if (request.sort != null && (request.sort < 0 || request.sort > 9999)) return "排序须为0至9999";
        if (request.remark != null && request.remark.length() > 255) return "备注不能超过255个字符";
        return null;
    }

    private static String defaultStatus(TemplateRequest request) { return request.status == null || request.status.isBlank() ? "0" : request.status; }
    private static int defaultSort(TemplateRequest request) { return request.sort == null ? 0 : request.sort; }
    private static String safeSummary(TemplateRequest request) { return request.summary == null ? "" : request.summary.trim(); }
    private static String safeRemark(TemplateRequest request) { return request.remark == null ? "" : request.remark.trim(); }
}
