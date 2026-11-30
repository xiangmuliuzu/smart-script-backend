package com.smartscript.platform.content.mapper;

import java.util.List;
import com.smartscript.platform.content.domain.AiPrompt;

/**
 * AI 创作提示词配置数据层
 *
 * 依据：云端 script_platform_dev 库 sys_ai_prompt 表。
 *
 * @author xiangsipeng
 */
public interface AiPromptMapper
{
    /**
     * 查询提示词列表（promptKey 模糊、capability/status 精确；列表不返回大文本）
     *
     * @param query 查询条件
     * @return 提示词集合
     */
    List<AiPrompt> selectPromptList(AiPrompt query);

    /**
     * 通过 ID 查询（含 content / defaultContent）
     *
     * @param promptId 提示词 ID
     * @return 提示词（无则 null）
     */
    AiPrompt selectPromptById(Long promptId);

    /**
     * 通过 key 查询（含 content，供 AI 调用注入）
     *
     * @param promptKey 唯一编码
     * @return 提示词（无则 null）
     */
    AiPrompt selectPromptByKey(String promptKey);

    /**
     * 统计行数（首次启动自动 seed 用）
     *
     * @return 行数
     */
    int countPrompts();

    /**
     * 新增提示词
     *
     * @param prompt 提示词
     * @return 影响行数
     */
    int insertPrompt(AiPrompt prompt);

    /**
     * 修改提示词（content / status / remark 等非空字段）
     *
     * @param prompt 提示词
     * @return 影响行数
     */
    int updatePrompt(AiPrompt prompt);
}
