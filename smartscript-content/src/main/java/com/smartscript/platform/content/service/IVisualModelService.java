package com.smartscript.platform.content.service;

import java.util.List;
import java.util.Map;

import com.smartscript.platform.content.domain.VisualModel;

/**
 * 视觉模型目录服务。
 *
 * 管理端维护生图 / 生视频模型；创作者端只读取启用的 video 模型用于视频生成选择。
 */
public interface IVisualModelService
{
    List<VisualModel> selectVisualModelList(VisualModel query);

    VisualModel selectVisualModelById(Long modelId);

    VisualModel insertVisualModel(VisualModel model);

    VisualModel updateVisualModel(VisualModel model);

    void deleteVisualModelById(Long modelId);

    /** 把模型设为同类型默认（需启用）。 */
    void setDefault(Long modelId);

    /** 创作者端可选视频模型（启用，默认项在前）。 */
    List<Map<String, Object>> listVideoModelOptions();

    /**
     * 解析本次生成使用的视频模型。
     *
     * @param requestedKey 用户选择的模型标识；为空取默认模型
     * @return 目录中无可用视频模型时返回 null（调用方回退环境配置）
     * @throws IllegalArgumentException 指定模型不存在或已停用
     */
    VisualModel resolveVideoModel(String requestedKey);
}
