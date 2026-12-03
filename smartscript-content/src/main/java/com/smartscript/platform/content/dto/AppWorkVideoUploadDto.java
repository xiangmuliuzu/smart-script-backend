package com.smartscript.platform.content.dto;

/** 创作者上传自有成片的入参；文件本身由 multipart 字段 file 传入。 */
public class AppWorkVideoUploadDto
{
    private Long workId;

    /** 归入的分镜（可选；上传成片可以不绑定分镜）。 */
    private Long storyboardId;

    /** 关联章节（可选；不绑定分镜时用它标明成片归属哪一章）。 */
    private Long chapterId;

    private String title;

    private String summary;

    /** 客户端读取到的视频时长（秒，可选）。 */
    private Integer durationSeconds;

    public Long getWorkId()
    {
        return workId;
    }

    public void setWorkId(Long workId)
    {
        this.workId = workId;
    }

    public Long getStoryboardId()
    {
        return storyboardId;
    }

    public void setStoryboardId(Long storyboardId)
    {
        this.storyboardId = storyboardId;
    }

    public Long getChapterId()
    {
        return chapterId;
    }

    public void setChapterId(Long chapterId)
    {
        this.chapterId = chapterId;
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

    public Integer getDurationSeconds()
    {
        return durationSeconds;
    }

    public void setDurationSeconds(Integer durationSeconds)
    {
        this.durationSeconds = durationSeconds;
    }
}
