package com.smartscript.platform.content.service.impl;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import com.smartscript.platform.content.domain.AiSkill;
import com.smartscript.platform.content.domain.AiSkillUser;
import com.smartscript.platform.content.domain.AiSkillUserFile;
import com.smartscript.platform.content.mapper.AiSkillMapper;
import com.smartscript.platform.content.mapper.AiSkillUserMapper;
import com.smartscript.platform.content.service.AiSkillBundleSupport;
import com.smartscript.platform.content.service.IAiSkillService;

/**
 * AI 导演风格 skill 服务实现
 *
 * 名称唯一校验：新增/修改均校验 skill_name（修改排除自身），重复抛
 * IllegalArgumentException（控制器转 400），绝不落库重复名称。
 *
 * 用户级定制：公司基线存 sys_ai_skill（只读），用户改动存
 * sys_ai_skill_user / sys_ai_skill_user_file，读取时按 file_path 覆盖合并。
 * 还原 = 删除该用户的覆盖行，自然回落到公司当前基线。
 *
 * @author xiangsipeng
 */
@Service
public class AiSkillServiceImpl implements IAiSkillService
{
    /** 单个 skill 文件大小上限（与管理员端一致：300KB） */
    private static final long MAX_FILE_BYTES = 300L * 1024;

    /** 整个 skill 包大小上限（与管理员端一致：2MB） */
    private static final long MAX_TOTAL_BYTES = 2L * 1024 * 1024;

    @Autowired
    private AiSkillMapper aiSkillMapper;

    @Autowired
    private AiSkillUserMapper aiSkillUserMapper;

    @Override
    public List<AiSkill> selectSkillList(AiSkill query)
    {
        return aiSkillMapper.selectSkillList(query);
    }

    @Override
    public AiSkill selectSkillById(Long id)
    {
        return aiSkillMapper.selectSkillById(id);
    }

    @Override
    public AiSkill insertSkill(AiSkill skill)
    {
        AiSkill hit = aiSkillMapper.checkSkillNameUnique(skill.getSkillName(), null);
        if (hit != null)
        {
            throw new IllegalArgumentException("skill 名称已存在: " + skill.getSkillName());
        }
        aiSkillMapper.insertSkill(skill);
        return skill;
    }

    @Override
    public AiSkill updateSkill(AiSkill skill)
    {
        AiSkill hit = aiSkillMapper.checkSkillNameUnique(skill.getSkillName(), skill.getId());
        if (hit != null)
        {
            throw new IllegalArgumentException("skill 名称已存在: " + skill.getSkillName());
        }
        aiSkillMapper.updateSkill(skill);
        return skill;
    }

    @Override
    public void deleteSkillById(Long id)
    {
        aiSkillMapper.deleteSkillById(id);
    }

    @Override
    public List<AiSkill> selectEnabledSkillBrief()
    {
        return aiSkillMapper.selectEnabledSkillBrief();
    }

    @Override
    public String resolveSkillContent(Long skillId)
    {
        return resolveSkillContent(skillId, null);
    }

    @Override
    public String resolveSkillContent(Long skillId, Long userId)
    {
        if (skillId == null)
        {
            return null;
        }
        AiSkill skill = aiSkillMapper.selectSkillById(skillId);
        if (skill == null || !"0".equals(skill.getStatus()))
        {
            return null;
        }
        List<AiSkillBundleSupport.Entry> merged = mergedEntries(skill, userId);
        if (merged.isEmpty())
        {
            return null;
        }
        // 多文件 skill 包（整目录上传）：全包拼装后注入，单文件 skill 仍走原逻辑
        if (skill.getFileTree() != null && !skill.getFileTree().isBlank())
        {
            String prompt = AiSkillBundleSupport.toPrompt(skill.getSkillName(),
                    AiSkillBundleSupport.format(merged));
            return (prompt == null || prompt.isBlank()) ? null : prompt;
        }
        String content = merged.get(0).getContent();
        return (content == null || content.isBlank()) ? null : content.trim();
    }

    @Override
    public Map<String, Object> listSkillFiles(Long skillId, Long userId)
    {
        AiSkill skill = requireSkill(skillId);
        List<AiSkillBundleSupport.Entry> base = baseEntries(skill);
        List<AiSkillUserFile> overrides = userId == null ? List.of()
                : aiSkillUserMapper.selectUserFiles(userId, skillId);
        Map<String, String> overrideMap = new LinkedHashMap<>();
        for (AiSkillUserFile file : overrides)
        {
            overrideMap.put(file.getFilePath(), file.getContent());
        }
        Set<String> basePaths = new LinkedHashSet<>();
        List<Map<String, Object>> files = new ArrayList<>();
        for (AiSkillBundleSupport.Entry entry : base)
        {
            basePaths.add(entry.getPath());
            boolean edited = overrideMap.containsKey(entry.getPath());
            String content = edited ? overrideMap.get(entry.getPath()) : entry.getContent();
            files.add(fileItem(entry.getPath(), entry.getContent(), content, edited, false));
        }
        // 基线已下架、但用户还留着的覆盖：单独列出，提示不再注入
        for (Map.Entry<String, String> override : overrideMap.entrySet())
        {
            if (!basePaths.contains(override.getKey()))
            {
                files.add(fileItem(override.getKey(), "", override.getValue(), true, true));
            }
        }
        AiSkillUser meta = userId == null ? null : aiSkillUserMapper.selectUserMeta(userId, skillId);
        String currentHash = baseHash(base);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("skillId", skill.getId());
        result.put("skillName", skill.getSkillName());
        result.put("skillType", skill.getSkillType());
        result.put("fileName", skill.getFileName());
        result.put("fileCount", base.size());
        result.put("customized", !overrides.isEmpty());
        result.put("customizedFiles", overrides.size());
        result.put("baseHash", meta == null ? "" : nullToEmpty(meta.getBaseHash()));
        result.put("currentBaseHash", currentHash);
        result.put("baseChanged", meta != null && !currentHash.equals(nullToEmpty(meta.getBaseHash())));
        result.put("files", files);
        return result;
    }

    @Override
    public Map<String, Object> readSkillFile(Long skillId, Long userId, String filePath)
    {
        AiSkill skill = requireSkill(skillId);
        String path = normalizePath(filePath);
        AiSkillBundleSupport.Entry base = findEntry(baseEntries(skill), path);
        if (base == null)
        {
            throw new IllegalArgumentException("文件不存在或已被公司下架: " + path);
        }
        AiSkillUserFile override = userId == null ? null
                : aiSkillUserMapper.selectUserFile(userId, skillId, path);
        String content = override == null ? base.getContent() : override.getContent();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("path", path);
        result.put("content", content);
        result.put("baseContent", base.getContent());
        result.put("edited", override != null);
        result.put("baseSize", sizeOf(base.getContent()));
        result.put("size", sizeOf(content));
        return result;
    }

    @Override
    public Map<String, Object> saveSkillFile(Long skillId, Long userId, String filePath, String content)
    {
        if (userId == null)
        {
            throw new IllegalArgumentException("请先登录后再保存 skill 修改");
        }
        AiSkill skill = requireSkill(skillId);
        String path = normalizePath(filePath);
        List<AiSkillBundleSupport.Entry> base = baseEntries(skill);
        AiSkillBundleSupport.Entry target = findEntry(base, path);
        if (target == null)
        {
            throw new IllegalArgumentException("只能修改公司基线中已有的文件: " + path);
        }
        String text = content == null ? "" : stripBom(content);
        long bytes = sizeOf(text);
        if (bytes > MAX_FILE_BYTES)
        {
            throw new IllegalArgumentException("单个文件超过 300KB，请精简后再保存");
        }
        long total = 0;
        for (AiSkillBundleSupport.Entry entry : base)
        {
            total += entry.getPath().equals(path) ? bytes : sizeOf(entry.getContent());
        }
        if (total > MAX_TOTAL_BYTES)
        {
            throw new IllegalArgumentException("整个 skill 包超过 2MB，请精简后再保存");
        }
        // base_hash 只在首次插入时写入；后续保存不覆盖，便于持续提示「公司原版已更新」
        aiSkillUserMapper.upsertUserMeta(userId, skillId, baseHash(base));
        aiSkillUserMapper.upsertUserFile(userId, skillId, path, text);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("path", path);
        result.put("edited", true);
        result.put("customizedFiles", aiSkillUserMapper.countUserFiles(userId, skillId));
        return result;
    }

    @Override
    public Map<String, Object> revertSkillFile(Long skillId, Long userId, String filePath)
    {
        if (userId == null)
        {
            throw new IllegalArgumentException("请先登录后再还原 skill");
        }
        requireSkill(skillId);
        String path = normalizePath(filePath);
        aiSkillUserMapper.deleteUserFile(userId, skillId, path);
        int left = aiSkillUserMapper.countUserFiles(userId, skillId);
        if (left == 0)
        {
            aiSkillUserMapper.deleteUserMeta(userId, skillId);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("path", path);
        result.put("edited", false);
        result.put("customizedFiles", left);
        result.put("customized", left > 0);
        return result;
    }

    @Override
    public Map<String, Object> revertSkill(Long skillId, Long userId)
    {
        if (userId == null)
        {
            throw new IllegalArgumentException("请先登录后再还原 skill");
        }
        requireSkill(skillId);
        aiSkillUserMapper.deleteUserFiles(userId, skillId);
        aiSkillUserMapper.deleteUserMeta(userId, skillId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("skillId", skillId);
        result.put("customized", false);
        result.put("customizedFiles", 0);
        return result;
    }

    /** 基线文件集合：多文件包解析 file_tree；单文件用 file_name + file_content 合成一条 */
    private List<AiSkillBundleSupport.Entry> baseEntries(AiSkill skill)
    {
        List<AiSkillBundleSupport.Entry> entries = AiSkillBundleSupport.parse(skill.getFileTree());
        if (!entries.isEmpty())
        {
            return entries;
        }
        String path = (skill.getFileName() == null || skill.getFileName().isBlank())
                ? "SKILL.md" : skill.getFileName().trim();
        List<AiSkillBundleSupport.Entry> single = new ArrayList<>();
        single.add(new AiSkillBundleSupport.Entry(path,
                skill.getFileContent() == null ? "" : skill.getFileContent()));
        return single;
    }

    /** 基线 + 用户覆盖合并；未改的文件仍用基线，孤儿覆盖不参与注入 */
    private List<AiSkillBundleSupport.Entry> mergedEntries(AiSkill skill, Long userId)
    {
        List<AiSkillBundleSupport.Entry> base = baseEntries(skill);
        if (userId == null || base.isEmpty())
        {
            return base;
        }
        List<AiSkillUserFile> overrides = aiSkillUserMapper.selectUserFiles(userId, skill.getId());
        if (overrides == null || overrides.isEmpty())
        {
            return base;
        }
        Map<String, String> overrideMap = new LinkedHashMap<>();
        for (AiSkillUserFile file : overrides)
        {
            overrideMap.put(file.getFilePath(), file.getContent());
        }
        List<AiSkillBundleSupport.Entry> merged = new ArrayList<>(base.size());
        for (AiSkillBundleSupport.Entry entry : base)
        {
            String content = overrideMap.get(entry.getPath());
            merged.add(new AiSkillBundleSupport.Entry(entry.getPath(),
                    content == null ? entry.getContent() : content));
        }
        return merged;
    }

    private AiSkill requireSkill(Long skillId)
    {
        AiSkill skill = skillId == null ? null : aiSkillMapper.selectSkillById(skillId);
        if (skill == null)
        {
            throw new IllegalArgumentException("skill 不存在");
        }
        return skill;
    }

    private AiSkillBundleSupport.Entry findEntry(List<AiSkillBundleSupport.Entry> entries, String path)
    {
        for (AiSkillBundleSupport.Entry entry : entries)
        {
            if (entry.getPath().equals(path))
            {
                return entry;
            }
        }
        return null;
    }

    private Map<String, Object> fileItem(String path, String baseContent, String content,
            boolean edited, boolean orphan)
    {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("path", path);
        item.put("name", path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path);
        item.put("baseSize", sizeOf(baseContent));
        item.put("size", sizeOf(content));
        item.put("edited", edited);
        item.put("orphan", orphan);
        return item;
    }

    /** 路径归一化：反斜杠转正斜杠、去 ./ 与开头 /，拒绝 .. 越界 */
    private String normalizePath(String raw)
    {
        if (raw == null)
        {
            throw new IllegalArgumentException("文件路径不能为空");
        }
        String path = raw.trim().replace('\\', '/');
        while (path.startsWith("./"))
        {
            path = path.substring(2);
        }
        while (path.startsWith("/"))
        {
            path = path.substring(1);
        }
        if (path.isBlank() || path.contains(".."))
        {
            throw new IllegalArgumentException("文件路径不合法");
        }
        return path;
    }

    /** 基线内容指纹：路径 + 内容按顺序串接后取 SHA-256 */
    private String baseHash(List<AiSkillBundleSupport.Entry> entries)
    {
        StringBuilder sb = new StringBuilder();
        for (AiSkillBundleSupport.Entry entry : entries)
        {
            sb.append(entry.getPath()).append('\u0000').append(entry.getContent()).append('\u0001');
        }
        try
        {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes)
            {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        }
        catch (Exception e)
        {
            return "hash-unavailable";
        }
    }

    private long sizeOf(String text)
    {
        return text == null ? 0 : text.getBytes(StandardCharsets.UTF_8).length;
    }

    private String nullToEmpty(String text)
    {
        return text == null ? "" : text;
    }

    /** 去掉 UTF-8 BOM（Windows 记事本保存的 md 常带 BOM，会让首个标题失效） */
    private String stripBom(String text)
    {
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }
}