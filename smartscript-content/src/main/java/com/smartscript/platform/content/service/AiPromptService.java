package com.smartscript.platform.content.service;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import com.smartscript.platform.content.domain.AiPrompt;
import com.smartscript.platform.content.mapper.AiPromptMapper;

/**
 * AI 创作提示词服务：库内可编辑版本 + 内置默认兜底。
 *
 * 取用顺序：sys_ai_prompt 中 status=0 的 content → 内置默认（AiPrompts）。
 * 表不存在、查询失败、内容为空，一律回落默认，保证创作链路不因配置页故障中断。
 *
 * 缓存：启动时全量载入，保存/恢复默认/启停后刷新，避免每次 AI 调用多查一次库。
 *
 * @author xiangsipeng
 */
@Service
public class AiPromptService
{
    private static final Logger log = LoggerFactory.getLogger(AiPromptService.class);

    /** 单条提示词内容上限（字符） */
    public static final int CONTENT_MAX = 20000;

    @Autowired
    private AiPromptMapper aiPromptMapper;

    /** key -> 当前生效内容 */
    private final Map<String, String> cache = new ConcurrentHashMap<>();

    /** 表是否可用（首次探测失败后不再反复打日志） */
    private volatile boolean tableReady = true;

    @PostConstruct
    public void init()
    {
        try
        {
            // 每次都对准内置目录：缺的补插、元信息与「默认内容」同步，已改过的 content 保持不动
            syncDefaults();
            reload();
            log.info("AI 提示词已载入 {} 条", cache.size());
        }
        catch (Exception e)
        {
            tableReady = false;
            log.warn("sys_ai_prompt 不可用，提示词回落内置默认：{}", e.getMessage());
        }
    }

    /**
     * 把内置目录同步进库：新增 key 直接插入；已有 key 只更新元信息与 default_content，
     * 不动用户改过的 content（content 为空时才补默认），保证「恢复默认」永远恢复代码里的最新版本。
     */
    private void syncDefaults()
    {
        for (AiPrompts.Def def : AiPrompts.all().values())
        {
            AiPrompt row = aiPromptMapper.selectPromptByKey(def.getKey());
            if (row == null)
            {
                AiPrompt insert = new AiPrompt();
                insert.setPromptKey(def.getKey());
                insert.setPromptName(def.getName());
                insert.setCapability(def.getCapability());
                insert.setScene(def.getScene());
                insert.setContent(def.getContent());
                insert.setDefaultContent(def.getContent());
                insert.setVariables(def.getVariables());
                insert.setLocked(def.isLocked() ? "1" : "0");
                insert.setStatus("0");
                insert.setRemark("系统初始化");
                aiPromptMapper.insertPrompt(insert);
                continue;
            }
            AiPrompt update = new AiPrompt();
            update.setPromptId(row.getPromptId());
            boolean changed = false;
            if (!eq(def.getName(), row.getPromptName()))
            {
                update.setPromptName(def.getName());
                changed = true;
            }
            if (!eq(def.getCapability(), row.getCapability()))
            {
                update.setCapability(def.getCapability());
                changed = true;
            }
            if (!eq(def.getScene(), row.getScene()))
            {
                update.setScene(def.getScene());
                changed = true;
            }
            if (!eq(def.getVariables(), row.getVariables()))
            {
                update.setVariables(def.getVariables());
                changed = true;
            }
            String locked = def.isLocked() ? "1" : "0";
            if (!locked.equals(row.getLocked()))
            {
                update.setLocked(locked);
                changed = true;
            }
            if (!eq(def.getContent(), row.getDefaultContent()))
            {
                update.setDefaultContent(def.getContent());
                changed = true;
            }
            if (row.getContent() == null || row.getContent().isEmpty())
            {
                update.setContent(def.getContent());
                changed = true;
            }
            if (changed)
            {
                aiPromptMapper.updatePrompt(update);
            }
        }
    }

    private static boolean eq(String a, String b)
    {
        return a == null ? b == null : a.equals(b);
    }

    /** 全量刷新缓存 */
    public synchronized void reload()
    {
        cache.clear();
        AiPrompt query = new AiPrompt();
        query.setStatus("0");
        List<AiPrompt> rows = aiPromptMapper.selectPromptList(query);
        if (rows == null)
        {
            return;
        }
        for (AiPrompt row : rows)
        {
            AiPrompt full = aiPromptMapper.selectPromptByKey(row.getPromptKey());
            if (full != null && full.getContent() != null && !full.getContent().isEmpty())
            {
                cache.put(full.getPromptKey(), full.getContent());
            }
        }
    }

    /**
     * 取渲染后的提示词：库内版本优先，缺失回落默认；未知占位符原样保留。
     *
     * @param key  提示词编码（AiPrompts 常量）
     * @param vars 占位符取值
     * @return 渲染后的提示词（永不为 null）
     */
    public String render(String key, Map<String, String> vars)
    {
        String template = cache.get(key);
        if (template == null || template.isEmpty())
        {
            template = AiPrompts.defaultContent(key);
        }
        return AiPrompts.render(template, vars);
    }

    /** 取当前生效模板原文（预览/排查用） */
    public String template(String key)
    {
        String template = cache.get(key);
        return template == null || template.isEmpty() ? AiPrompts.defaultContent(key) : template;
    }

    /**
     * 保存内容：校验非空、必须保留全部占位符、长度上限。
     *
     * @return null 表示成功，否则为错误提示
     */
    public String updateContent(Long promptId, String content)
    {
        AiPrompt row = aiPromptMapper.selectPromptById(promptId);
        if (row == null)
        {
            return "提示词不存在";
        }
        String text = content == null ? "" : content.trim();
        if (text.isEmpty())
        {
            return "提示词内容不能为空";
        }
        if (text.length() > CONTENT_MAX)
        {
            return "提示词内容不能超过 " + CONTENT_MAX + " 字";
        }
        String missing = missingVariables(row.getPromptKey(), text);
        if (!missing.isEmpty())
        {
            return "缺少占位符：" + missing + "（这些位置会被系统数据替换，不能删除）";
        }
        AiPrompt update = new AiPrompt();
        update.setPromptId(promptId);
        update.setContent(text);
        aiPromptMapper.updatePrompt(update);
        cache.put(row.getPromptKey(), text);
        return null;
    }

    /** 恢复默认 */
    public String reset(Long promptId)
    {
        AiPrompt row = aiPromptMapper.selectPromptById(promptId);
        if (row == null)
        {
            return "提示词不存在";
        }
        String def = row.getDefaultContent();
        if (def == null || def.isEmpty())
        {
            def = AiPrompts.defaultContent(row.getPromptKey());
        }
        AiPrompt update = new AiPrompt();
        update.setPromptId(promptId);
        update.setContent(def);
        aiPromptMapper.updatePrompt(update);
        cache.put(row.getPromptKey(), def);
        return null;
    }

    /** 启停：停用后 AI 调用回落默认 */
    public String updateStatus(Long promptId, String status)
    {
        AiPrompt row = aiPromptMapper.selectPromptById(promptId);
        if (row == null)
        {
            return "提示词不存在";
        }
        String value = "1".equals(status) ? "1" : "0";
        AiPrompt update = new AiPrompt();
        update.setPromptId(promptId);
        update.setStatus(value);
        aiPromptMapper.updatePrompt(update);
        if ("1".equals(value))
        {
            cache.remove(row.getPromptKey());
        }
        else if (row.getContent() != null && !row.getContent().isEmpty())
        {
            cache.put(row.getPromptKey(), row.getContent());
        }
        return null;
    }

    /** 列表 */
    public List<AiPrompt> list(AiPrompt query)
    {
        List<AiPrompt> rows = aiPromptMapper.selectPromptList(query == null ? new AiPrompt() : query);
        return rows == null ? new ArrayList<>() : rows;
    }

    /** 详情 */
    public AiPrompt detail(Long promptId)
    {
        return aiPromptMapper.selectPromptById(promptId);
    }

    /** 占位符完整性校验：返回缺失占位符（逗号分隔），空串表示通过 */
    public static String missingVariables(String key, String content)
    {
        String variables = AiPrompts.variables(key);
        if (variables == null || variables.isEmpty())
        {
            return "";
        }
        List<String> missing = new ArrayList<>();
        for (String name : variables.split(","))
        {
            String var = name.trim();
            if (var.isEmpty())
            {
                continue;
            }
            if (!content.contains("{{" + var + "}}") && !content.contains("{{ " + var + " }}"))
            {
                missing.add("{{" + var + "}}");
            }
        }
        return String.join("、", missing);
    }
}
