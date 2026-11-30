package com.smartscript.platform.content.controller.admin;

import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.smartscript.platform.content.domain.AiPrompt;
import com.smartscript.platform.content.service.AiPromptService;

/**
 * AI 创作提示词配置（PC 后台「ai创作skill和模型配置 · 提示词配置」tab）
 *
 * 路由前缀 /api/v1/admin/content/ai-prompt。
 * 只做「读列表 / 读详情 / 改内容 / 恢复默认 / 启停」五件事：
 * 提示词由代码 seed，不支持管理端新增或删除，避免出现代码里没有调用点的空行。
 *
 * @author xiangsipeng
 */
@RestController
@RequestMapping("/api/v1/admin/content/ai-prompt")
public class AiPromptAdminController extends BaseController
{
    @Autowired
    private AiPromptService aiPromptService;

    /** 列表（promptKey 模糊、capability/status 精确；分页） */
    @GetMapping("/list")
    public TableDataInfo list(AiPrompt query)
    {
        startPage();
        List<AiPrompt> list = aiPromptService.list(query);
        return getDataTable(list);
    }

    /** 详情（含 content / defaultContent，供编辑与预览） */
    @GetMapping("/{promptId}")
    public AjaxResult getInfo(@PathVariable Long promptId)
    {
        AiPrompt prompt = aiPromptService.detail(promptId);
        if (prompt == null)
        {
            return AjaxResult.error("提示词不存在");
        }
        return AjaxResult.success(prompt);
    }

    /** 保存内容 */
    @PutMapping("/{promptId}")
    public AjaxResult edit(@PathVariable Long promptId, @RequestBody AiPrompt body)
    {
        String error = aiPromptService.updateContent(promptId, body == null ? null : body.getContent());
        return error == null ? AjaxResult.success() : AjaxResult.error(error);
    }

    /** 恢复默认 */
    @PostMapping("/{promptId}/reset")
    public AjaxResult reset(@PathVariable Long promptId)
    {
        String error = aiPromptService.reset(promptId);
        return error == null ? AjaxResult.success() : AjaxResult.error(error);
    }

    /** 启停（停用后 AI 调用回落默认文案） */
    @PutMapping("/{promptId}/status")
    public AjaxResult status(@PathVariable Long promptId, @RequestParam("status") String status)
    {
        String error = aiPromptService.updateStatus(promptId, status);
        return error == null ? AjaxResult.success() : AjaxResult.error(error);
    }
}
