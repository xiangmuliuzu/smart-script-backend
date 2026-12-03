package com.smartscript.platform.content.dto;

/** 创作者编辑视频基本信息（不含集与分镜）的入参。 */
public class AppWorkVideoUpdateDto
{
    private String title;
    private String summary;
    private String coverUrl;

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

    public String getCoverUrl()
    {
        return coverUrl;
    }

    public void setCoverUrl(String coverUrl)
    {
        this.coverUrl = coverUrl;
    }
}
