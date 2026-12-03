package com.smartscript.platform.content.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Param;
import com.smartscript.platform.content.domain.VisualModel;

/**
 * 视觉模型目录 Mapper（sys_visual_model）
 *
 * @author smartscript
 */
public interface VisualModelMapper
{
    /** 模型列表（modelKey/displayName 模糊、modelType/status 精确） */
    List<VisualModel> selectVisualModelList(VisualModel query);

    /** 模型详情 */
    VisualModel selectVisualModelById(Long modelId);

    /** 按模型标识与类型查（未启用也返回，供调用前校验） */
    VisualModel selectVisualModelByKey(@Param("modelKey") String modelKey,
                                       @Param("modelType") String modelType);

    /** 启用模型（status='0'，按默认、sort、id 升序；modelType 空则不限类型） */
    List<VisualModel> selectEnabledVisualModelList(@Param("modelType") String modelType);

    /** 同类型 + 同标识唯一校验（排除自身） */
    VisualModel checkModelKeyUnique(@Param("modelKey") String modelKey,
                                    @Param("modelType") String modelType,
                                    @Param("excludeId") Long excludeId);

    /** 新增 */
    int insertVisualModel(VisualModel model);

    /** 修改 */
    int updateVisualModel(VisualModel model);

    /** 删除 */
    int deleteVisualModelById(Long modelId);

    /** 清除某类型下的默认标记 */
    int clearDefaultFlag(@Param("modelType") String modelType);

    /** 把目标模型标记为该类型默认 */
    int markDefault(Long modelId);
}
