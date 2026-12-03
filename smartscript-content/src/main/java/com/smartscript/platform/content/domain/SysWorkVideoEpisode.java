package com.smartscript.platform.content.domain;

import java.util.Date;

/**
 * 成片分集对象 sys_work_video_episode
 *
 * 一期集代表「已结构化的成片单元」：由剧本章节生成，
 * 记录来源章节、关联分镜数与预计时长；文件字段为后续上传预留。
 *
 * @author smartscript
 */
public class SysWorkVideoEpisode
{
    /** 分集ID */
    private Long videoEpisodeId;

    /** 视频ID */
    private Long videoId;

    /** 集号，从1开始 */
    private Integer episodeNo;

    /** 分集标题 */
    private String title;

    /** 来源剧本章节ID */
    private Long sourceChapterId;

    /** 关联分镜数 */
    private Integer storyboardCount;

    /** 状态：structured；预留 uploading/ready/failed */
    private String status;

    /** 排序 */
    private Integer sortNo;

    /** 预计时长（秒） */
    private Integer durationSeconds;

    /** 对象存储key（预留） */
    private String objectKey;

    /** 对外地址（预留） */
    private String fileUrl;

    /** 文件大小（预留） */
    private Long fileSize;

    private Date createTime;

    private Date updateTime;

    public Long getVideoEpisodeId()
    {
        return videoEpisodeId;
    }

    public void setVideoEpisodeId(Long videoEpisodeId)
    {
        this.videoEpisodeId = videoEpisodeId;
    }

    public Long getVideoId()
    {
        return videoId;
    }

    public void setVideoId(Long videoId)
    {
        this.videoId = videoId;
    }

    public Integer getEpisodeNo()
    {
        return episodeNo;
    }

    public void setEpisodeNo(Integer episodeNo)
    {
        this.episodeNo = episodeNo;
    }

    public String getTitle()
    {
        return title;
    }

    public void setTitle(String title)
    {
        this.title = title;
    }

    public Long getSourceChapterId()
    {
        return sourceChapterId;
    }

    public void setSourceChapterId(Long sourceChapterId)
    {
        this.sourceChapterId = sourceChapterId;
    }

    public Integer getStoryboardCount()
    {
        return storyboardCount;
    }

    public void setStoryboardCount(Integer storyboardCount)
    {
        this.storyboardCount = storyboardCount;
    }

    public String getStatus()
    {
        return status;
    }

    public void setStatus(String status)
    {
        this.status = status;
    }

    public Integer getSortNo()
    {
        return sortNo;
    }

    public void setSortNo(Integer sortNo)
    {
        this.sortNo = sortNo;
    }

    public Integer getDurationSeconds()
    {
        return durationSeconds;
    }

    public void setDurationSeconds(Integer durationSeconds)
    {
        this.durationSeconds = durationSeconds;
    }

    public String getObjectKey()
    {
        return objectKey;
    }

    public void setObjectKey(String objectKey)
    {
        this.objectKey = objectKey;
    }

    public String getFileUrl()
    {
        return fileUrl;
    }

    public void setFileUrl(String fileUrl)
    {
        this.fileUrl = fileUrl;
    }

    public Long getFileSize()
    {
        return fileSize;
    }

    public void setFileSize(Long fileSize)
    {
        this.fileSize = fileSize;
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
}
