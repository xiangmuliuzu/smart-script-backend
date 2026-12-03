package com.smartscript.platform.content.domain;

import java.util.Date;

/**
 * 视觉模型目录（E 模块）
 *
 * 管理端「视觉模型管理」维护生图 / 生视频模型；创作者生成视频时从启用的
 * video 模型中选择。model_key 是调用上游时使用的模型标识，同一类型内唯一；
 * default_size 是该模型的默认出片尺寸（width*height），不同模型支持的尺寸不同。
 *
 * @author smartscript
 */
public class VisualModel
{
    /** 类型：生视频 */
    public static final String TYPE_VIDEO = "video";

    /** 类型：生图 */
    public static final String TYPE_IMAGE = "image";

    /** 模型 ID */
    private Long modelId;

    /** 模型标识（调用上游时使用） */
    private String modelKey;

    /** 展示名称 */
    private String displayName;

    /** 类型：video 生视频 / image 生图 */
    private String modelType;

    /** 服务商 */
    private String provider;

    /** 免费额度说明 */
    private String freeQuota;

    /** 计费说明 */
    private String priceNote;

    /** 默认出片尺寸（宽*高），空则用上游默认 */
    private String defaultSize;

    /** 请求的出片时长（秒）；空或 0 表示用上游模型默认（多数模型固定 5 秒） */
    private Integer durationSeconds;

    /** 状态：0启用 1停用 */
    private String status;

    /** 同类型内默认：1 是 0 否 */
    private Integer isDefault;

    /** 排序（小者优先） */
    private Integer sort;

    /** 备注 */
    private String remark;

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;

    public Long getModelId()
    {
        return modelId;
    }

    public void setModelId(Long modelId)
    {
        this.modelId = modelId;
    }

    public String getModelKey()
    {
        return modelKey;
    }

    public void setModelKey(String modelKey)
    {
        this.modelKey = modelKey;
    }

    public String getDisplayName()
    {
        return displayName;
    }

    public void setDisplayName(String displayName)
    {
        this.displayName = displayName;
    }

    public String getModelType()
    {
        return modelType;
    }

    public void setModelType(String modelType)
    {
        this.modelType = modelType;
    }

    public String getProvider()
    {
        return provider;
    }

    public void setProvider(String provider)
    {
        this.provider = provider;
    }

    public String getFreeQuota()
    {
        return freeQuota;
    }

    public void setFreeQuota(String freeQuota)
    {
        this.freeQuota = freeQuota;
    }

    public String getPriceNote()
    {
        return priceNote;
    }

    public void setPriceNote(String priceNote)
    {
        this.priceNote = priceNote;
    }

    public String getDefaultSize()
    {
        return defaultSize;
    }

    public void setDefaultSize(String defaultSize)
    {
        this.defaultSize = defaultSize;
    }

    public Integer getDurationSeconds()
    {
        return durationSeconds;
    }

    public void setDurationSeconds(Integer durationSeconds)
    {
        this.durationSeconds = durationSeconds;
    }

    public String getStatus()
    {
        return status;
    }

    public void setStatus(String status)
    {
        this.status = status;
    }

    public Integer getIsDefault()
    {
        return isDefault;
    }

    public void setIsDefault(Integer isDefault)
    {
        this.isDefault = isDefault;
    }

    public Integer getSort()
    {
        return sort;
    }

    public void setSort(Integer sort)
    {
        this.sort = sort;
    }

    public String getRemark()
    {
        return remark;
    }

    public void setRemark(String remark)
    {
        this.remark = remark;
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
