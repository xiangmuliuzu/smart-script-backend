package com.smartscript.platform.content.dto;

/** 创作者自由创作视频的入参：不关联剧本、分镜与人物资产，只按提示词生成。 */
public class AppWorkVideoPromptDto
{
    private String title;
    private String summary;

    /** 创作提示词（必填）。 */
    private String prompt;

    /** 视频模型标识（可选；空则用视觉模型目录里的默认视频模型）。 */
    private String model;

    public String getTitle()
    {
        return title;
    }

    public void setTitle(String title)
    {
        this.title = title;
    }

    public String getSummary()
    {
        return summary;
    }

    public void setSummary(String summary)
    {
        this.summary = summary;
    }

    public String getPrompt()
    {
        return prompt;
    }

    public void setPrompt(String prompt)
    {
        this.prompt = prompt;
    }

    public String getModel()
    {
        return model;
    }

    public void setModel(String model)
    {
        this.model = model;
    }
}
