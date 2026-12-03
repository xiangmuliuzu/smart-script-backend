package com.smartscript.platform.content.controller.admin;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.smartscript.platform.content.domain.VisualModel;
import com.smartscript.platform.content.service.IVisualModelService;

/**
 * 视觉模型目录（PC 后台）。
 *
 * 路由前缀 /api/v1/admin/content/visual-model。
 * 生图 / 生视频模型统一在此维护：模型标识、展示名、类型、免费额度、计费说明、
 * 默认出片尺寸、启停与默认项。创作者端视频生成只读取启用的 video 模型。
 *
 * @author smartscript
 */
@RestController
@RequestMapping("/api/v1/admin/content/visual-model")
public class VisualModelAdminController extends BaseController
{
    @Autowired
    private IVisualModelService visualModelService;

    @GetMapping("/list")
    public TableDataInfo list(VisualModel query)
    {
        startPage();
        List<VisualModel> list = visualModelService.selectVisualModelList(query);
        return getDataTable(list);
    }

    @GetMapping("/{modelId}")
    public AjaxResult getInfo(@PathVariable Long modelId)
    {
        VisualModel model = visualModelService.selectVisualModelById(modelId);
        if (model == null)
        {
            return AjaxResult.error("模型不存在");
        }
        return AjaxResult.success(model);
    }

    @PostMapping
    public AjaxResult add(@RequestBody VisualModel model)
    {
        try
        {
            return AjaxResult.success(visualModelService.insertVisualModel(model));
        }
        catch (IllegalArgumentException e)
        {
            return AjaxResult.error(e.getMessage());
        }
    }

    @PutMapping
    public AjaxResult edit(@RequestBody VisualModel model)
    {
        try
        {
            return AjaxResult.success(visualModelService.updateVisualModel(model));
        }
        catch (IllegalArgumentException e)
        {
            return AjaxResult.error(e.getMessage());
        }
    }

    @DeleteMapping("/{modelId}")
    public AjaxResult remove(@PathVariable Long modelId)
    {
        visualModelService.deleteVisualModelById(modelId);
        return AjaxResult.success();
    }

    /** 设为同类型默认模型 */
    @PostMapping("/{modelId}/default")
    public AjaxResult setDefault(@PathVariable Long modelId)
    {
        try
        {
            visualModelService.setDefault(modelId);
            return AjaxResult.success();
        }
        catch (IllegalArgumentException e)
        {
            return AjaxResult.error(e.getMessage());
        }
    }
}
