package com.ruoyi.web.controller.content;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.enums.BusinessType;
import com.smartscript.platform.user.service.AppFileUploadService;
import com.smartscript.platform.user.exception.AppAuthException;

/** 管理端通用图片素材。删除仅移除元数据，保留文件供已有引用使用。 */
@RestController
@RequestMapping("/api/v1/admin/content/gallery")
public class GalleryAdminController extends BaseController
{
    private final JdbcTemplate jdbc;
    private final AppFileUploadService upload;
    public GalleryAdminController(JdbcTemplate jdbc, AppFileUploadService upload)
    {
        this.jdbc = jdbc;
        this.upload = upload;
    }

    @PreAuthorize("@ss.hasPermi('content:gallery:list')")
    @GetMapping("/list")
    public TableDataInfo list(@RequestParam(required = false) String name,
                              @RequestParam(required = false) String type,
                              @RequestParam(required = false) String style,
                              @RequestParam(defaultValue = "1") int pageNum,
                              @RequestParam(defaultValue = "10") int pageSize,
                              @RequestParam(defaultValue = "false") boolean includeGroups)
    {
        if (includeGroups) return groupedList(name, type, style, pageNum, pageSize);
        if (type != null && !type.isBlank() && !validType(type))
            throw new IllegalArgumentException("素材类型不正确");
        if (style != null && !style.isBlank() && !"unclassified".equals(style) && !validStyle(style))
            throw new IllegalArgumentException("图片风格不正确");
        pageNum = Math.max(1, pageNum);
        pageSize = Math.max(1, Math.min(pageSize, 100));
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (name != null && !name.isBlank())
        {
            where.append(" AND name LIKE CONCAT('%', ?, '%')");
            args.add(name.trim());
        }
        if (type != null && !type.isBlank())
        {
            where.append(" AND type = ?");
            args.add(type);
        }
        if ("unclassified".equals(style))
        {
            where.append(" AND style IS NULL");
        }
        else if (style != null && !style.isBlank())
        {
            where.append(" AND style = ?");
            args.add(style);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM sys_gallery_image" + where, Long.class, args.toArray());
        args.add(pageSize);
        args.add(((long) pageNum - 1) * pageSize);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, name, type, style, image_url AS imageUrl, create_by AS createBy, create_time AS createTime, update_by AS updateBy, update_time AS updateTime FROM sys_gallery_image"
                + where + " ORDER BY id DESC LIMIT ? OFFSET ?", args.toArray());
        TableDataInfo result = new TableDataInfo(rows, total == null ? 0 : total);
        result.setCode  (200);
        result.setMsg("查询成功");
        return result;
    }

    private TableDataInfo groupedList(String name, String type, String style, int pageNum, int pageSize)
    {
        if (type != null && !type.isBlank() && !validType(type)) throw new IllegalArgumentException("素材类型不正确");
        if (style != null && !style.isBlank() && !"unclassified".equals(style) && !validStyle(style))
            throw new IllegalArgumentException("图片风格不正确");
        pageNum = Math.max(1, pageNum);
        pageSize = Math.max(1, Math.min(pageSize, 100));
        String source = " FROM (SELECT id,name,type,style,image_url,create_by,create_time,update_by,update_time,'image' AS recordKind FROM sys_gallery_image"
                + " UNION ALL SELECT id,name,'character' AS type,style,NULL AS image_url,create_by,create_time,update_by,update_time,'group' AS recordKind FROM sys_gallery_group) gallery WHERE 1=1";
        List<Object> args = new ArrayList<>();
        if (name != null && !name.isBlank()) { source += " AND name LIKE CONCAT('%', ?, '%')"; args.add(name.trim()); }
        if (type != null && !type.isBlank()) { source += " AND type=?"; args.add(type); }
        if ("unclassified".equals(style)) source += " AND style IS NULL";
        else if (style != null && !style.isBlank()) { source += " AND style=?"; args.add(style); }
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + source, Long.class, args.toArray());
        args.add(pageSize);
        args.add(((long) pageNum - 1) * pageSize);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id,name,type,style,image_url AS imageUrl,create_by AS createBy,create_time AS createTime,update_by AS updateBy,update_time AS updateTime,recordKind" + source + " ORDER BY create_time DESC,id DESC,recordKind DESC LIMIT ? OFFSET ?", args.toArray());
        List<Object> groupIds = new ArrayList<>();
        for (Map<String, Object> row : rows)
        {
            if ("group".equals(row.get("recordKind")) && row.get("id") != null)
            {
                groupIds.add(row.get("id"));
            }
        }
        Map<Long, Map<String, Object>> viewsByGroup = new java.util.HashMap<>();
        if (!groupIds.isEmpty())
        {
            String placeholders = String.join(",", java.util.Collections.nCopies(groupIds.size(), "?"));
            jdbc.query("SELECT group_id, angle, image_url FROM sys_gallery_group_view WHERE group_id IN (" + placeholders + ")",
                    rs -> {
                        long gid = rs.getLong("group_id");
                        viewsByGroup.computeIfAbsent(gid, k -> new java.util.LinkedHashMap<>())
                                .put(rs.getString("angle"), rs.getString("image_url"));
                    },
                    groupIds.toArray());
        }
        for (Map<String, Object> row : rows)
        {
            if ("group".equals(row.get("recordKind")))
            {
                Object idObj = row.get("id");
                Map<String, Object> views = idObj instanceof Number
                        ? viewsByGroup.getOrDefault(((Number) idObj).longValue(), new java.util.LinkedHashMap<>())
                        : new java.util.LinkedHashMap<>();
                row.put("views", views);
            }
        }
        TableDataInfo result = new TableDataInfo(rows, total == null ? 0 : total);
        result.setCode(200);
        result.setMsg("查询成功");
        return result;
    }

    @PreAuthorize("@ss.hasPermi('content:gallery:add')")
    @Log(title = "通用图库", businessType = BusinessType.INSERT)
    @PostMapping("/upload")
    public AjaxResult upload(@RequestParam("file") MultipartFile file, @RequestParam String name,
                             @RequestParam String type, @RequestParam(required = false) String style)
    {
        String error = validate(name, type, style);
        if (error != null) return AjaxResult.error(error);
        // 共用已校验真实图片内容、尺寸、像素与扩展名的上传服务。
        Map<String, Object> uploaded;
        try
        {
            uploaded = upload.uploadImage(file);
        }
        catch (AppAuthException e)
        {
            int status = e.getHttpStatus();
            if (status == 413) return AjaxResult.error(413, "图片不能超过5MB");
            if (status == 400) return AjaxResult.error(400, e.getMessage());
            return AjaxResult.error("上传失败，请稍后重试");
        }
        String path = (String) uploaded.get("path");
        String user = getUsername();
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO sys_gallery_image(name,type,style,image_url,create_by,create_time,update_by,update_time) VALUES(?,?,?,?,?,NOW(),?,NOW())",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, name.trim());
            ps.setString(2, type);
            ps.setString(3, normalizeStyle(style));
            ps.setString(4, path);
            ps.setString(5, user);
            ps.setString(6, user);
            return ps;
        }, key);
        return AjaxResult.success(jdbc.queryForMap(
                "SELECT id,name,type,style,image_url AS imageUrl,create_by AS createBy,create_time AS createTime,update_by AS updateBy,update_time AS updateTime FROM sys_gallery_image WHERE id=?",
                key.getKey().longValue()));
    }

    public static class EditRequest
    {
        private String name;
        private String type;
        private String style;
        private boolean styleProvided;
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getStyle() { return style; }
        public void setStyle(String style) { this.style = style; this.styleProvided = true; }
    }

    @PreAuthorize("@ss.hasPermi('content:gallery:edit')")
    @Log(title = "通用图库", businessType = BusinessType.UPDATE)
    @PutMapping("/{id}")
    public AjaxResult edit(@PathVariable long id, @RequestBody EditRequest request)
    {
        String error = validate(request.name, request.type, request.style);
        if (error != null) return AjaxResult.error(error);
        return toAjax(jdbc.update("UPDATE sys_gallery_image SET name=?,type=?,style=CASE WHEN ? THEN ? ELSE style END,update_by=?,update_time=NOW() WHERE id=?",
                request.name.trim(), request.type, request.styleProvided, normalizeStyle(request.style), getUsername(), id));
    }

    public static class BatchEditRequest
    {
        private List<Long> ids;
        private String type;
        private String style;
        public List<Long> getIds() { return ids; }
        public void setIds(List<Long> ids) { this.ids = ids; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getStyle() { return style; }
        public void setStyle(String style) { this.style = style; }
    }

    @PreAuthorize("@ss.hasPermi('content:gallery:edit')")
    @Log(title = "通用图库批量编辑", businessType = BusinessType.UPDATE)
    @PutMapping("/batch")
    public AjaxResult batchEdit(@RequestBody BatchEditRequest request)
    {
        if (request.ids == null || request.ids.isEmpty() || request.ids.size() > 100
                || request.ids.stream().anyMatch(id -> id == null || id <= 0))
            return AjaxResult.error("请选择1至100张图片");
        if (request.type == null && request.style == null) return AjaxResult.error("请选择要修改的类型或风格");
        if (request.type != null && !validType(request.type)) return AjaxResult.error("素材类型不正确");
        if (request.style != null && !validStyle(request.style)) return AjaxResult.error("图片风格不正确");
        List<Object> args = new ArrayList<>();
        args.add(request.type);
        args.add(request.style);
        args.add(getUsername());
        args.addAll(request.ids);
        String placeholders = String.join(",", java.util.Collections.nCopies(request.ids.size(), "?"));
        return toAjax(jdbc.update("UPDATE sys_gallery_image SET type=COALESCE(?,type),style=COALESCE(?,style),update_by=?,update_time=NOW() WHERE id IN (" + placeholders + ")", args.toArray()));
    }

    @PreAuthorize("@ss.hasPermi('content:gallery:remove')")
    @Log(title = "通用图库", businessType = BusinessType.DELETE)
    @DeleteMapping("/{id}")
    public AjaxResult remove(@PathVariable long id)
    {
        return toAjax(jdbc.update("DELETE FROM sys_gallery_image WHERE id=?", id));
    }

    public static class GroupRequest
    {
        private String name;
        private String style;
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getStyle() { return style; }
        public void setStyle(String style) { this.style = style; }
    }

    @PreAuthorize("@ss.hasPermi('content:gallery:add') and @ss.hasPermi('content:gallery:edit')")
    @Log(title = "人物三视图", businessType = BusinessType.INSERT)
    @PostMapping("/groups")
    public AjaxResult createGroup(@RequestBody GroupRequest request)
    {
        String error = validate(request.name, "character", request.style);
        if (error != null) return AjaxResult.error(error);
        String user = getUsername();
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("INSERT INTO sys_gallery_group(name,style,create_by,create_time,update_by,update_time) VALUES(?,?,?,NOW(),?,NOW())", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, request.name.trim());
            ps.setString(2, normalizeStyle(request.style));
            ps.setString(3, user);
            ps.setString(4, user);
            return ps;
        }, key);
        return AjaxResult.success(java.util.Collections.singletonMap("id", key.getKey().longValue()));
    }

    @PreAuthorize("@ss.hasPermi('content:gallery:edit')")
    @Log(title = "人物三视图", businessType = BusinessType.UPDATE)
    @PutMapping("/groups/{id}")
    public AjaxResult editGroup(@PathVariable long id, @RequestBody GroupRequest request)
    {
        String error = validate(request.name, "character", request.style);
        if (error != null) return AjaxResult.error(error);
        return toAjax(jdbc.update("UPDATE sys_gallery_group SET name=?,style=?,update_by=?,update_time=NOW() WHERE id=?", request.name.trim(), normalizeStyle(request.style), getUsername(), id));
    }

    @PreAuthorize("@ss.hasPermi('content:gallery:remove')")
    @Log(title = "人物三视图", businessType = BusinessType.DELETE)
    @DeleteMapping("/groups/{id}")
    public AjaxResult removeGroup(@PathVariable long id)
    {
        return toAjax(jdbc.update("DELETE FROM sys_gallery_group WHERE id=?", id));
    }

    @PreAuthorize("@ss.hasPermi('content:gallery:edit')")
    @Log(title = "人物三视图", businessType = BusinessType.UPDATE)
    @PostMapping("/groups/{id}/views/{angle}")
    public AjaxResult uploadGroupView(@PathVariable long id, @PathVariable String angle, @RequestParam("file") MultipartFile file)
    {
        if (!validAngle(angle)) return AjaxResult.error("视角不正确");
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM sys_gallery_group WHERE id=?", Integer.class, id);
        if (exists == null || exists == 0) return AjaxResult.error("人物素材不存在");
        Map<String, Object> uploaded;
        try { uploaded = upload.uploadImage(file); }
        catch (AppAuthException e)
        {
            if (e.getHttpStatus() == 413) return AjaxResult.error(413, "图片不能超过5MB");
            if (e.getHttpStatus() == 400) return AjaxResult.error(400, e.getMessage());
            return AjaxResult.error("上传失败，请稍后重试");
        }
        String path = (String) uploaded.get("path");
        jdbc.update("INSERT INTO sys_gallery_group_view(group_id,angle,image_url) VALUES(?,?,?) ON DUPLICATE KEY UPDATE image_url=VALUES(image_url)", id, angle, path);
        return AjaxResult.success(java.util.Collections.singletonMap("imageUrl", path));
    }

    @PreAuthorize("@ss.hasPermi('content:gallery:edit')")
    @Log(title = "人物三视图", businessType = BusinessType.UPDATE)
    @DeleteMapping("/groups/{id}/views/{angle}")
    public AjaxResult removeGroupView(@PathVariable long id, @PathVariable String angle)
    {
        if (!validAngle(angle)) return AjaxResult.error("视角不正确");
        return toAjax(jdbc.update("DELETE FROM sys_gallery_group_view WHERE group_id=? AND angle=?", id, angle));
    }

    private static boolean validAngle(String angle) { return "front".equals(angle) || "side".equals(angle) || "back".equals(angle); }

    private static boolean validType(String type) { return "character".equals(type) || "other".equals(type); }
    private static boolean validStyle(String style)
    {
        return "2d".equals(style) || "3d_anime".equals(style) || "photorealistic".equals(style) || "semi_realistic".equals(style);
    }
    private static String normalizeStyle(String style) { return style == null || style.isBlank() ? null : style; }
    private static String validate(String name, String type, String style)
    {
        if (name == null || name.isBlank() || name.trim().length() > 100) return "名称须为1至100个字符";
        if (!validType(type)) return "素材类型不正确";
        if (normalizeStyle(style) != null && !validStyle(style)) return "图片风格不正确";
        return null;
    }
}
