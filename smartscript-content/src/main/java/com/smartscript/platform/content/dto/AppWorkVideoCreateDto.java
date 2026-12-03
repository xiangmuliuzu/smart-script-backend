package com.smartscript.platform.content.dto;

/** 创作者新建视频的入参：按单个分镜生成一条视频。 */
public class AppWorkVideoCreateDto
{
    private String title;
    private String summary;
    private Long storyboardId;

    /** 视频模型标识（可选；空则用视觉模型目录里的默认视频模型）。 */
    private String model;

    public String getModel()
    {
        return model;
    }

    public void setModel(String model)
    {
        this.model = model;
    }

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

    public Long getStoryboardId()
    {
        return storyboardId;
    }

    public void setStoryboardId(Long storyboardId)
    {
        this.storyboardId = storyboardId;
    }
}
