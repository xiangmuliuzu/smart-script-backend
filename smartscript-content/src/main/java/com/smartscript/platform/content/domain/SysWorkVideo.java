package com.smartscript.platform.content.domain;

import org.apache.commons.lang3.builder.ToStringBuilder;
import org.apache.commons.lang3.builder.ToStringStyle;
import com.ruoyi.common.core.domain.BaseEntity;

/**
 * 创作者成片对象 sys_work_video
 *
 * 说明：成片是独立聚合，不挂在 sys_work 的 work_type 上；
 * work_id 只表示「引用哪部剧本」，视频状态与剧本状态互不影响。
 *
 * @author smartscript
 */
public class SysWorkVideo extends BaseEntity
{
    private static final long serialVersionUID = 1L;

    /** 视频ID */
    private Long videoId;

    /** 业务编号，如 VD202612020001 */
    private String videoNo;

    /** 关联剧本ID */
    private Long workId;

    /** 来源分镜ID（一个分镜生成一条视频） */
    private Long sourceStoryboardId;

    /** 来源章节ID */
    private Long sourceChapterId;

    /** 来源镜头号（分镜内从 1 起）；自由创作视频为空 */
    private Integer shotNo;

    /** 来源镜头内容快照（生成那一刻的镜头行原文，分镜后续修改不影响已生成视频） */
    private String shotText;

    /** 创作者用户ID */
    private Long ownerId;

    /** 视频名称 */
    private String title;

    /** 封面地址 */
    private String coverUrl;

    /** 简介 */
    private String summary;

    /** 状态：draft/reviewing/approved/revision/rejected/published/offline */
    private String status;

    /** 预计总时长（秒） */
    private Integer durationSeconds;

    /** 总文件大小（字节） */
    private Long totalSize;

    /** 生成视频地址 */
    private String videoUrl;

    /** 视频生成任务ID */
    private String generationTaskId;

    /** 生成状态：queued/running/succeeded/failed */
    private String generationStatus;

    /** 生成失败原因 */
    private String generationError;

    /** 当前版本ID */
    private Long currentVersionId;

    /** 最近一次审核记录ID */
    private Long latestReviewId;

    /** 发布时间 */
    private java.util.Date publishedAt;

    /** 是否删除：0 否 1 是 */
    private Integer isDeleted;

    public Long getVideoId()
    {
        return videoId;
    }

    public void setVideoId(Long videoId)
    {
        this.videoId = videoId;
    }

    public String getVideoNo()
    {
        return videoNo;
    }

    public void setVideoNo(String videoNo)
    {
        this.videoNo = videoNo;
    }

    public Long getWorkId()
    {
        return workId;
    }

    public void setWorkId(Long workId)
    {
        this.workId = workId;
    }

    public Long getSourceStoryboardId()
    {
        return sourceStoryboardId;
    }

    public void setSourceStoryboardId(Long sourceStoryboardId)
    {
        this.sourceStoryboardId = sourceStoryboardId;
    }

    public Long getSourceChapterId()
    {
        return sourceChapterId;
    }

    public void setSourceChapterId(Long sourceChapterId)
    {
        this.sourceChapterId = sourceChapterId;
    }

    public Integer getShotNo()
    {
        return shotNo;
    }

    public void setShotNo(Integer shotNo)
    {
        this.shotNo = shotNo;
    }

    public String getShotText()
    {
        return shotText;
    }

    public void setShotText(String shotText)
    {
        this.shotText = shotText;
    }

    public Long getOwnerId()
    {
        return ownerId;
    }

    public void setOwnerId(Long ownerId)
    {
        this.ownerId = ownerId;
    }

    public String getTitle()
    {
        return title;
    }

    public void setTitle(String title)
    {
        this.title = title;
    }

    public String getCoverUrl()
    {
        return coverUrl;
    }

    public void setCoverUrl(String coverUrl)
    {
        this.coverUrl = coverUrl;
    }

    public String getSummary()
    {
        return summary;
    }

    public void setSummary(String summary)
    {
        this.summary = summary;
    }

    public String getStatus()
    {
        return status;
    }

    public void setStatus(String status)
    {
        this.status = status;
    }

    public Integer getDurationSeconds()
    {
        return durationSeconds;
    }

    public void setDurationSeconds(Integer durationSeconds)
    {
        this.durationSeconds = durationSeconds;
    }

    public Long getTotalSize()
    {
        return totalSize;
    }

    public void setTotalSize(Long totalSize)
    {
        this.totalSize = totalSize;
    }

    public String getVideoUrl()
    {
        return videoUrl;
    }

    public void setVideoUrl(String videoUrl)
    {
        this.videoUrl = videoUrl;
    }

    public String getGenerationTaskId()
    {
        return generationTaskId;
    }

    public void setGenerationTaskId(String generationTaskId)
    {
        this.generationTaskId = generationTaskId;
    }

    public String getGenerationStatus()
    {
        return generationStatus;
    }

    public void setGenerationStatus(String generationStatus)
    {
        this.generationStatus = generationStatus;
    }

    public String getGenerationError()
    {
        return generationError;
    }

    public void setGenerationError(String generationError)
    {
        this.generationError = generationError;
    }

    public Long getCurrentVersionId()
    {
        return currentVersionId;
    }

    public void setCurrentVersionId(Long currentVersionId)
    {
        this.currentVersionId = currentVersionId;
    }

    public Long getLatestReviewId()
    {
        return latestReviewId;
    }

    public void setLatestReviewId(Long latestReviewId)
    {
        this.latestReviewId = latestReviewId;
    }

    public java.util.Date getPublishedAt()
    {
        return publishedAt;
    }

    public void setPublishedAt(java.util.Date publishedAt)
    {
        this.publishedAt = publishedAt;
    }

    public Integer getIsDeleted()
    {
        return isDeleted;
    }

    public void setIsDeleted(Integer isDeleted)
    {
        this.isDeleted = isDeleted;
    }

    @Override
    public String toString()
    {
        return new ToStringBuilder(this, ToStringStyle.MULTI_LINE_STYLE)
                .append("videoId", getVideoId())
                .append("videoNo", getVideoNo())
                .append("workId", getWorkId())
                .append("sourceStoryboardId", getSourceStoryboardId())
                .append("sourceChapterId", getSourceChapterId())
                .append("ownerId", getOwnerId())
                .append("title", getTitle())
                .append("coverUrl", getCoverUrl())
                .append("summary", getSummary())
                .append("status", getStatus())
                .append("durationSeconds", getDurationSeconds())
                .append("totalSize", getTotalSize())
                .append("videoUrl", getVideoUrl())
                .append("generationTaskId", getGenerationTaskId())
                .append("generationStatus", getGenerationStatus())
                .append("generationError", getGenerationError())
                .append("currentVersionId", getCurrentVersionId())
                .append("latestReviewId", getLatestReviewId())
                .append("publishedAt", getPublishedAt())
                .append("isDeleted", getIsDeleted())
                .append("createBy", getCreateBy())
                .append("createTime", getCreateTime())
                .append("updateBy", getUpdateBy())
                .append("updateTime", getUpdateTime())
                .append("remark", getRemark())
                .toString();
    }
}
