package com.smartscript.platform.review.service;

import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 审核侧提示词读取：统一从 sys_ai_prompt 取管理端可编辑版本，缺表/缺行/停用时回落内置默认。
 *
 * 放在 review 模块是为了避免与 content 模块形成循环依赖（content 依赖 review）；
 * 表结构与数据仍由 content 模块的 AiPromptService 初始化与维护，同一份数据、同一套编码。
 * 审核调用频率低，这里直接查库不做缓存，保存后下一次审核立即生效。
 *
 * @author xiangsipeng
 */
@Component
public class ReviewPromptText
{
    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    /**
     * 取提示词并替换占位符。
     *
     * @param key      提示词编码（与 content 模块 AiPrompts 一致）
     * @param fallback 表不可用时的内置默认文案
     * @param vars     占位符取值（{{name}}）
     * @return 渲染后的提示词（永不为 null）
     */
    public String text(String key, String fallback, Map<String, String> vars)
    {
        String template = fallback == null ? "" : fallback;
        if (jdbcTemplate != null)
        {
            try
            {
                List<String> rows = jdbcTemplate.queryForList(
                        "select content from sys_ai_prompt where prompt_key = ? and status = '0' limit 1",
                        String.class, key);
                if (rows != null && !rows.isEmpty() && rows.get(0) != null && !rows.get(0).isBlank())
                {
                    template = rows.get(0);
                }
            }
            catch (Exception ignored)
            {
                // 表不存在或查询失败：回落内置默认，审核链路不中断
            }
        }
        if (vars == null || vars.isEmpty())
        {
            return template;
        }
        String result = template;
        for (Map.Entry<String, String> entry : vars.entrySet())
        {
            result = result.replace("{{" + entry.getKey() + "}}", entry.getValue() == null ? "" : entry.getValue());
        }
        return result;
    }
}
