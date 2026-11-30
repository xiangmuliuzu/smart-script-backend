package com.smartscript.platform.content.domain;

import java.util.Date;

/**
 * AI 创作提示词配置（管理端「ai创作skill和模型配置 · 提示词配置」页）
 *
 * 依据：云端 script_platform_dev 库 sys_ai_prompt 表。
 * prompt_key 唯一，content 为可编辑版本（占位符 {{name}}）；
 * default_content 保存内置默认版本，供「恢复默认」使用。
 *
 * @author xiangsipeng
 */
public class AiPrompt
{
    /** 提示词 ID */
    private Long promptId;

    /** 唯一编码，如 ai.write */
    private String promptKey;

    /** 展示名称 */
    private String promptName;

    /** 能力分组：write / polish / outline / storyboard / batch / summary */
    private String capability;

    /** 所在位置：system / user */
    private String scene;

    /** 可编辑内容（含 {{var}} 占位符） */
    private String content;

    /** 默认内容（恢复默认用） */
    private String defaultContent;

    /** 可用占位符，逗号分隔 */
    private String variables;

    /** 是否与后端输出解析强绑定：1 是 / 0 否 */
    private String locked;

    /** 状态：0启用 1停用 */
    private String status;

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

    /** 备注 */
    private String remark;

    /** 内容字数（列表回显用，非库字段） */
    private Integer contentLength;

    public Long getPromptId()
    {
        return promptId;
    }

    public void setPromptId(Long promptId)
    {
        this.promptId = promptId;
    }

    public String getPromptKey()
    {
        return promptKey;
    }

    public void setPromptKey(String promptKey)
    {
        this.promptKey = promptKey;
    }

    public String getPromptName()
    {
        return promptName;
    }

    public void setPromptName(String promptName)
    {
        this.promptName = promptName;
    }

    public String getCapability()
    {
        return capability;
    }

    public void setCapability(String capability)
    {
        this.capability = capability;
    }

    public String getScene()
    {
        return scene;
    }

    public void setScene(String scene)
    {
        this.scene = scene;
    }

    public String getContent()
    {
        return content;
    }

    public void setContent(String content)
    {
        this.content = content;
    }

    public String getDefaultContent()
    {
        return defaultContent;
    }

    public void setDefaultContent(String defaultContent)
    {
        this.defaultContent = defaultContent;
    }

    public String getVariables()
    {
        return variables;
    }

    public void setVariables(String variables)
    {
        this.variables = variables;
    }

    public String getLocked()
    {
        return locked;
    }

    public void setLocked(String locked)
    {
        this.locked = locked;
    }

    public String getStatus()
    {
        return status;
    }

    public void setStatus(String status)
    {
        this.status = status;
    }

    public Date getCreateTime()
    {
        return createTime;
    }

    public void setCreateTime(Date createTime)
    {
        this.createTime = createTime;
    }

    public Date getUpdateTime()
    {
        return updateTime;
    }

    public void setUpdateTime(Date updateTime)
    {
        this.updateTime = updateTime;
    }

    public String getRemark()
    {
        return remark;
    }

    public void setRemark(String remark)
    {
        this.remark = remark;
    }

    public Integer getContentLength()
    {
        return contentLength;
    }

    public void setContentLength(Integer contentLength)
    {
        this.contentLength = contentLength;
    }
}
