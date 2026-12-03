package com.smartscript.platform.content.domain;

import java.util.Date;

/**
 * 成片版本记录对象 sys_work_video_version
 *
 * 说明：版本只记集列表快照（manifestJson），不复制视频文件。
 * created_by / created_at 与 BaseEntity 的 create_by / create_time 语义不同
 * （业务列而非若依审计列），因此本类不继承 BaseEntity，用 creatorId / createdAt。
 *
 * @author smartscript
 */
public class SysWorkVideoVersion
{
    /** 版本ID */
    private Long versionId;

    /** 视频ID */
    private Long videoId;

    /** v1/v2 的数字部分 */
    private Integer versionNo;

    /** 版本说明 */
    private String note;

    /** 该版本集列表快照（JSON 字符串） */
    private String manifestJson;

    /** 创建人用户ID */
    private Long creatorId;

    /** 创建时间 */
    private Date createdAt;

    public Long getVersionId()
    {
        return versionId;
    }

    public void setVersionId(Long versionId)
    {
        this.versionId = versionId;
    }

    public Long getVideoId()
    {
        return videoId;
    }

    public void setVideoId(Long videoId)
    {
        this.videoId = videoId;
    }

    public Integer getVersionNo()
    {
        return versionNo;
    }

    public void setVersionNo(Integer versionNo)
    {
        this.versionNo = versionNo;
    }

    public String getNote()
    {
        return note;
    }

    public void setNote(String note)
    {
        this.note = note;
    }

    public String getManifestJson()
    {
        return manifestJson;
    }

    public void setManifestJson(String manifestJson)
    {
        this.manifestJson = manifestJson;
    }

    public Long getCreatorId()
    {
        return creatorId;
    }

    public void setCreatorId(Long creatorId)
    {
        this.creatorId = creatorId;
    }

    public Date getCreatedAt()
    {
        return createdAt;
    }

    public void setCreatedAt(Date createdAt)
    {
        this.createdAt = createdAt;
    }
}
