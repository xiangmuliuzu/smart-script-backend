package com.smartscript.platform.content.dto;

/** 创作者新建视频的入参：按单个分镜生成一条视频。 */
public class AppWorkVideoCreateDto
{
    private String title;
    private String summary;
    private Long storyboardId;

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
