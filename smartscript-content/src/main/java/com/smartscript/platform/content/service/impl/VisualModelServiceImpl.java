package com.smartscript.platform.content.service.impl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartscript.platform.content.domain.VisualModel;
import com.smartscript.platform.content.mapper.VisualModelMapper;
import com.smartscript.platform.content.service.IVisualModelService;

/**
 * 视觉模型目录服务实现。
 *
 * 每个类型（video / image）维护一个默认模型：默认项停用或删除后自动提升
 * 该类型排序最前的启用模型，保证创作者端始终有可用选项。
 *
 * @author smartscript
 */
@Service
public class VisualModelServiceImpl implements IVisualModelService
{
    @Autowired
    private VisualModelMapper visualModelMapper;

    @Override
    public List<VisualModel> selectVisualModelList(VisualModel query)
    {
        return visualModelMapper.selectVisualModelList(query);
    }

    @Override
    public VisualModel selectVisualModelById(Long modelId)
    {
        return visualModelMapper.selectVisualModelById(modelId);
    }

    @Override
    @Transactional
    public VisualModel insertVisualModel(VisualModel model)
    {
        validate(model);
        model.setModelType(normalizeType(model.getModelType(), true));
        VisualModel hit = visualModelMapper.checkModelKeyUnique(model.getModelKey().trim(),
                model.getModelType(), null);
        if (hit != null)
        {
            throw new IllegalArgumentException("模型标识已存在: " + model.getModelKey());
        }
        model.setModelKey(model.getModelKey().trim());
        model.setDisplayName(model.getDisplayName().trim());
        model.setProvider(blankToDefault(model.getProvider(), "aliyun"));
        model.setFreeQuota(nullToEmpty(model.getFreeQuota()));
        model.setPriceNote(nullToEmpty(model.getPriceNote()));
        model.setDefaultSize(nullToEmpty(model.getDefaultSize()));
        model.setStatus(blankToDefault(model.getStatus(), "0"));
        model.setSort(model.getSort() == null ? 0 : model.getSort());
        boolean wantsDefault = model.getIsDefault() != null && model.getIsDefault() == 1;
        model.setIsDefault(wantsDefault ? 1 : 0);
        if (wantsDefault)
        {
            visualModelMapper.clearDefaultFlag(model.getModelType());
        }
        visualModelMapper.insertVisualModel(model);
        ensureDefaultInType(model.getModelType());
        return model;
    }

    @Override
    @Transactional
    public VisualModel updateVisualModel(VisualModel model)
    {
        if (model == null || model.getModelId() == null)
        {
            throw new IllegalArgumentException("模型 ID 不能为空");
        }
        VisualModel exist = visualModelMapper.selectVisualModelById(model.getModelId());
        if (exist == null)
        {
            throw new IllegalArgumentException("模型不存在");
        }
        if (model.getModelKey() != null)
        {
            model.setModelKey(model.getModelKey().trim());
        }
        if (model.getDisplayName() != null)
        {
            model.setDisplayName(model.getDisplayName().trim());
        }
        String type = model.getModelType();
        String effectiveType = type == null || type.isBlank() ? exist.getModelType()
                : normalizeType(type, false);
        model.setModelType(effectiveType);
        String effectiveKey = model.getModelKey() == null || model.getModelKey().isEmpty()
                ? exist.getModelKey() : model.getModelKey();
        VisualModel hit = visualModelMapper.checkModelKeyUnique(effectiveKey, effectiveType,
                model.getModelId());
        if (hit != null)
        {
            throw new IllegalArgumentException("模型标识已存在: " + effectiveKey);
        }
        boolean wantsDefault = model.getIsDefault() != null && model.getIsDefault() == 1;
        if (wantsDefault)
        {
            visualModelMapper.clearDefaultFlag(effectiveType);
        }
        visualModelMapper.updateVisualModel(model);
        ensureDefaultInType(exist.getModelType());
        if (!effectiveType.equals(exist.getModelType()))
        {
            ensureDefaultInType(effectiveType);
        }
        return visualModelMapper.selectVisualModelById(model.getModelId());
    }

    @Override
    @Transactional
    public void deleteVisualModelById(Long modelId)
    {
        VisualModel exist = visualModelMapper.selectVisualModelById(modelId);
        if (exist == null)
        {
            return;
        }
        visualModelMapper.deleteVisualModelById(modelId);
        ensureDefaultInType(exist.getModelType());
    }

    @Override
    @Transactional
    public void setDefault(Long modelId)
    {
        VisualModel model = visualModelMapper.selectVisualModelById(modelId);
        if (model == null)
        {
            throw new IllegalArgumentException("模型不存在");
        }
        if (!"0".equals(model.getStatus()))
        {
            throw new IllegalArgumentException("只能把启用的模型设为默认");
        }
        visualModelMapper.clearDefaultFlag(model.getModelType());
        visualModelMapper.markDefault(modelId);
    }

    @Override
    public List<Map<String, Object>> listVideoModelOptions()
    {
        List<Map<String, Object>> options = new ArrayList<>();
        for (VisualModel model : visualModelMapper.selectEnabledVisualModelList(VisualModel.TYPE_VIDEO))
        {
            Map<String, Object> option = new LinkedHashMap<>();
            option.put("modelKey", model.getModelKey());
            option.put("displayName", model.getDisplayName());
            option.put("freeQuota", model.getFreeQuota());
            option.put("priceNote", model.getPriceNote());
            option.put("defaultSize", model.getDefaultSize());
            option.put("durationSeconds", model.getDurationSeconds());
            option.put("isDefault", model.getIsDefault() != null && model.getIsDefault() == 1);
            options.add(option);
        }
        return options;
    }

    @Override
    public VisualModel resolveVideoModel(String requestedKey)
    {
        List<VisualModel> enabled = visualModelMapper.selectEnabledVisualModelList(VisualModel.TYPE_VIDEO);
        if (enabled.isEmpty())
        {
            return null;
        }
        if (requestedKey == null || requestedKey.isBlank())
        {
            return defaultOf(enabled);
        }
        String target = requestedKey.trim();
        for (VisualModel model : enabled)
        {
            if (target.equals(model.getModelKey()))
            {
                return model;
            }
        }
        throw new IllegalArgumentException("所选视频模型不可用，请重新选择");
    }

    /** 类型内没有默认时，把排序最前的启用模型设为默认。 */
    private void ensureDefaultInType(String modelType)
    {
        List<VisualModel> enabled = visualModelMapper.selectEnabledVisualModelList(modelType);
        if (enabled.isEmpty())
        {
            return;
        }
        for (VisualModel model : enabled)
        {
            if (model.getIsDefault() != null && model.getIsDefault() == 1)
            {
                return;
            }
        }
        visualModelMapper.markDefault(enabled.get(0).getModelId());
    }

    private static VisualModel defaultOf(List<VisualModel> enabled)
    {
        for (VisualModel model : enabled)
        {
            if (model.getIsDefault() != null && model.getIsDefault() == 1)
            {
                return model;
            }
        }
        return enabled.get(0);
    }

    private static void validate(VisualModel model)
    {
        if (model == null)
        {
            throw new IllegalArgumentException("请求体不能为空");
        }
        if (model.getModelKey() == null || model.getModelKey().isBlank())
        {
            throw new IllegalArgumentException("模型标识不能为空");
        }
        if (model.getDisplayName() == null || model.getDisplayName().isBlank())
        {
            throw new IllegalArgumentException("模型名称不能为空");
        }
    }

    private static String normalizeType(String modelType, boolean defaultOnBlank)
    {
        String type = modelType == null ? "" : modelType.trim().toLowerCase();
        if (type.isEmpty())
        {
            if (defaultOnBlank)
            {
                return VisualModel.TYPE_VIDEO;
            }
            throw new IllegalArgumentException("模型类型只能是 video（生视频）或 image（生图）");
        }
        if (!VisualModel.TYPE_VIDEO.equals(type) && !VisualModel.TYPE_IMAGE.equals(type))
        {
            throw new IllegalArgumentException("模型类型只能是 video（生视频）或 image（生图）");
        }
        return type;
    }

    private static String blankToDefault(String value, String fallback)
    {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String nullToEmpty(String value)
    {
        return value == null ? "" : value.trim();
    }
}
