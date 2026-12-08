package com.smartscript.platform.content.domain;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import org.apache.commons.lang3.builder.ToStringBuilder;
import org.apache.commons.lang3.builder.ToStringStyle;
import org.apache.ibatis.type.Alias;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.ruoyi.common.core.domain.BaseEntity;
import com.smartscript.platform.content.dto.AppWorkTagDto;

/**
 * 作品对象 sys_work
 *
 * 依据：云端 script_platform_dev 库 sys_work 表（附件5.1 表3-14）。
 * 表注释：作品表。
 *
 * 别名说明：@Alias("SysContentWork") 显式指定 MyBatis 类型别名，避免与
 * smartscript-trade 模块 com.smartscript.platform.trade.domain.SysWork 同短名
 * 冲突（typeAliasesPackage 按短名注册，两个 SysWork 别名重复导致启动失败）。
 * 类名保持 SysWork 不变，Mapper XML 中引用别名需用 SysContentWork。
 *
 * 说明（无文档依据，反推处理点）：
 * 1. created_at/updated_at 由数据库默认值维护，代码不读不写；Entity 只映射若依5通用字段
 *    （create_by/create_time/update_by/update_time/remark，继承 BaseEntity）。
 * 2. status 为 varchar(20)（非 tinyint），Entity 用 String 原样持有。
 * 3. trade_enabled/is_free/preview_enabled/is_copyrighted/is_deleted 为 tinyint，
 *    Entity 用 String（若依字典风格 "0"/"1"）。
 * 4. ext_json 为 json 类型，Entity 用 String 持有原文本，mapper xml 透传。
 * 5. authorName 为 JOIN 查询扩展字段（sys_user.nick_name）；tags 由 Service 层批量回填。
 * 6. recommendStatus/showScope 为书城页从 ext_json 解析的扩展字段（JSON_EXTRACT）。
 * 7. 主键 work_id 为 bigint，Entity 用 Long。
 *
 * @author xiangsipeng
 */
@Alias("SysContentWork")
public class SysWork extends BaseEntity
{
    private static final long serialVersionUID = 1L;

    /** 作品ID */
    private Long workId;

    /** 工作台查询返回的最近作品编辑时间。 */
    private Date lastEditedAt;

    public Date getLastEditedAt()
    {
        return lastEditedAt;
    }

    public void setLastEditedAt(Date lastEditedAt)
    {
        this.lastEditedAt = lastEditedAt;
    }

    /** 作品标题 */
    private String title;

    /** 封面地址 */
    private String cover;

    /** 作者ID */
    private Long authorId;

    /** 所属频道：146男频 147女频 */
    private Integer channelId;

    /** 标签筛选条件（sys_work_tag.tag_id，仅查询用） */
    private Long tagId;

    /** 作品类型 */
    private String workType;

    /** 上传类型 */
    private String uploadType;

    /** 篇幅类型 */
    private String lengthType;

    /** 简介 */
    private String summary;

    /** 价格（三档定价时同步为最低价，兼容列表/旧数据） */
    private BigDecimal price;

    /** 非独家授权价格 */
    private BigDecimal priceNonExclusive;

    /** 独家授权价格 */
    private BigDecimal priceExclusive;

    /** 改编授权价格 */
    private BigDecimal priceAdaptation;

    /** 作者自定义的授权定价档位（sys_work_license_price，详情按需回填） */
    private List<WorkLicensePrice> licensePrices;

    /** 交易类型 */
    private String tradeType;

    /** 是否开启交易（0=否 1=是） */
    private String tradeEnabled;

    /** 议价下限 */
    private BigDecimal negotiableMin;

    /** 议价上限 */
    private BigDecimal negotiableMax;

    /** 报价有效期（天） */
    private Integer quoteValidDays;

    /** 字数 */
    private Integer wordCount;

    /** 集数 */
    private Integer episodeCount;

    /** 时长 */
    private Integer duration;

    /** 是否免费（0=否 1=是） */
    private String isFree;

    /** 是否开启预览（0=否 1=是） */
    private String previewEnabled;

    /** 预览集数 */
    private Integer previewEpisodes;

    /** 状态（varchar(20)：如 draft/pending/approved/on_shelf/off_shelf 等） */
    private String status;

    /** 是否有版权（0=否 1=是） */
    private String isCopyrighted;

    /** 按证书和申请记录计算的登记状态；仅查询返回。 */
    private String copyrightRegistrationStatus;

    public String getCopyrightRegistrationStatus()
    {
        return copyrightRegistrationStatus;
    }

    public void setCopyrightRegistrationStatus(String copyrightRegistrationStatus)
    {
        this.copyrightRegistrationStatus = copyrightRegistrationStatus;
    }

    /** 浏览量 */
    private Integer viewCount;

    /** 收藏量 */
    private Integer favoriteCount;

    /** 销量 */
    private Integer saleCount;

    /** 评分 */
    private BigDecimal rating;

    /** 质量等级 */
    private String qualityLevel;

    /** 审核人ID */
    private Long reviewerId;

    /** 审核时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date reviewTime;

    /** 驳回原因 */
    private String rejectReason;

    /** 扩展JSON（书城推荐+展示范围，原文本透传） */
    private String extJson;

    /** 是否删除（0=否 1=是） */
    private String isDeleted;

    // ---- JOIN 扩展字段 ----

    /** 作者昵称（JOIN sys_user.nickname） */
    private String authorName;

    /** 标签集合（列表/详情查询后批量回填，供 PC 管理端展示） */
    private List<AppWorkTagDto> tags;

    // ---- 书城 ext_json 解析扩展字段 ----

    /** 推荐状态（从 ext_json 解析：home_hot/category_rec/none） */
    private String recommendStatus;

    /** 展示范围（从 ext_json 解析，JSON 数组原文本） */
    private String showScope;

    /** 推荐位次（从 ext_json 解析，数字越小越靠前） */
    private Integer recommendWeight;

    /** 推荐失效时间（从 ext_json 解析，yyyy-MM-dd HH:mm:ss） */
    private String recommendExpireAt;

    /** 搜索页推荐位次（从 ext_json 解析，数字越小越靠前；与首页热门位次独立，最多 6） */
    private Integer searchWeight;

    /** 查询用：是否只返回有推荐位的作品（不映射数据库列） */
    private Boolean hasRecommend;

    public SysWork()
    {
    }

    public Long getWorkId()
    {
        return workId;
    }

    public void setWorkId(Long workId)
    {
        this.workId = workId;
    }

    public String getTitle()
    {
        return title;
    }

    public void setTitle(String title)
    {
        this.title = title;
    }

    public String getCover()
    {
        return cover;
    }

    public void setCover(String cover)
    {
        this.cover = cover;
    }

    public Long getAuthorId()
    {
        return authorId;
    }

    public void setAuthorId(Long authorId)
    {
        this.authorId = authorId;
    }

    public Integer getChannelId()
    {
        return channelId;
    }

    public void setChannelId(Integer channelId)
    {
        this.channelId = channelId;
    }

    public Long getTagId()
    {
        return tagId;
    }

    public void setTagId(Long tagId)
    {
        this.tagId = tagId;
    }

    public List<AppWorkTagDto> getTags()
    {
        return tags;
    }

    public void setTags(List<AppWorkTagDto> tags)
    {
        this.tags = tags;
    }

    public String getWorkType()
    {
        return workType;
    }

    public void setWorkType(String workType)
    {
        this.workType = workType;
    }

    public String getUploadType()
    {
        return uploadType;
    }

    public void setUploadType(String uploadType)
    {
        this.uploadType = uploadType;
    }

    public String getLengthType()
    {
        return lengthType;
    }

    public void setLengthType(String lengthType)
    {
        this.lengthType = lengthType;
    }

    public String getSummary()
    {
        return summary;
    }

    public void setSummary(String summary)
    {
        this.summary = summary;
    }

    public BigDecimal getPrice()
    {
        return price;
    }

    public void setPrice(BigDecimal price)
    {
        this.price = price;
    }

    public BigDecimal getPriceNonExclusive()
    {
        return priceNonExclusive;
    }

    public void setPriceNonExclusive(BigDecimal priceNonExclusive)
    {
        this.priceNonExclusive = priceNonExclusive;
    }

    public BigDecimal getPriceExclusive()
    {
        return priceExclusive;
    }

    public void setPriceExclusive(BigDecimal priceExclusive)
    {
        this.priceExclusive = priceExclusive;
    }

    public BigDecimal getPriceAdaptation()
    {
        return priceAdaptation;
    }

    public void setPriceAdaptation(BigDecimal priceAdaptation)
    {
        this.priceAdaptation = priceAdaptation;
    }

    public List<WorkLicensePrice> getLicensePrices()
    {
        return licensePrices;
    }

    public void setLicensePrices(List<WorkLicensePrice> licensePrices)
    {
        this.licensePrices = licensePrices;
    }

    public String getTradeType()
    {
        return tradeType;
    }

    public void setTradeType(String tradeType)
    {
        this.tradeType = tradeType;
    }

    public String getTradeEnabled()
    {
        return tradeEnabled;
    }

    public void setTradeEnabled(String tradeEnabled)
    {
        this.tradeEnabled = tradeEnabled;
    }

    public BigDecimal getNegotiableMin()
    {
        return negotiableMin;
    }

    public void setNegotiableMin(BigDecimal negotiableMin)
    {
        this.negotiableMin = negotiableMin;
    }

    public BigDecimal getNegotiableMax()
    {
        return negotiableMax;
    }

    public void setNegotiableMax(BigDecimal negotiableMax)
    {
        this.negotiableMax = negotiableMax;
    }

    public Integer getQuoteValidDays()
    {
        return quoteValidDays;
    }

    public void setQuoteValidDays(Integer quoteValidDays)
    {
        this.quoteValidDays = quoteValidDays;
    }

    public Integer getWordCount()
    {
        return wordCount;
    }

    public void setWordCount(Integer wordCount)
    {
        this.wordCount = wordCount;
    }

    public Integer getEpisodeCount()
    {
        return episodeCount;
    }

    public void setEpisodeCount(Integer episodeCount)
    {
        this.episodeCount = episodeCount;
    }

    public Integer getDuration()
    {
        return duration;
    }

    public void setDuration(Integer duration)
    {
        this.duration = duration;
    }

    public String getIsFree()
    {
        return isFree;
    }

    public void setIsFree(String isFree)
    {
        this.isFree = isFree;
    }

    public String getPreviewEnabled()
    {
        return previewEnabled;
    }

    public void setPreviewEnabled(String previewEnabled)
    {
        this.previewEnabled = previewEnabled;
    }

    public Integer getPreviewEpisodes()
    {
        return previewEpisodes;
    }

    public void setPreviewEpisodes(Integer previewEpisodes)
    {
        this.previewEpisodes = previewEpisodes;
    }

    public String getStatus()
    {
        return status;
    }

    public void setStatus(String status)
    {
        this.status = status;
    }

    public String getIsCopyrighted()
    {
        return isCopyrighted;
    }

    public void setIsCopyrighted(String isCopyrighted)
    {
        this.isCopyrighted = isCopyrighted;
    }

    public Integer getViewCount()
    {
        return viewCount;
    }

    public void setViewCount(Integer viewCount)
    {
        this.viewCount = viewCount;
    }

    public Integer getFavoriteCount()
    {
        return favoriteCount;
    }

    public void setFavoriteCount(Integer favoriteCount)
    {
        this.favoriteCount = favoriteCount;
    }

    public Integer getSaleCount()
    {
        return saleCount;
    }

    public void setSaleCount(Integer saleCount)
    {
        this.saleCount = saleCount;
    }

    public BigDecimal getRating()
    {
        return rating;
    }

    public void setRating(BigDecimal rating)
    {
        this.rating = rating;
    }

    public String getQualityLevel()
    {
        return qualityLevel;
    }

    public void setQualityLevel(String qualityLevel)
    {
        this.qualityLevel = qualityLevel;
    }

    public Long getReviewerId()
    {
        return reviewerId;
    }

    public void setReviewerId(Long reviewerId)
    {
        this.reviewerId = reviewerId;
    }

    public Date getReviewTime()
    {
        return reviewTime;
    }

    public void setReviewTime(Date reviewTime)
    {
        this.reviewTime = reviewTime;
    }

    public String getRejectReason()
    {
        return rejectReason;
    }

    public void setRejectReason(String rejectReason)
    {
        this.rejectReason = rejectReason;
    }

    public String getExtJson()
    {
        return extJson;
    }

    public void setExtJson(String extJson)
    {
        this.extJson = extJson;
    }

    public String getIsDeleted()
    {
        return isDeleted;
    }

    public void setIsDeleted(String isDeleted)
    {
        this.isDeleted = isDeleted;
    }

    public String getAuthorName()
    {
        return authorName;
    }

    public void setAuthorName(String authorName)
    {
        this.authorName = authorName;
    }

    public String getRecommendStatus()
    {
        return recommendStatus;
    }

    public void setRecommendStatus(String recommendStatus)
    {
        this.recommendStatus = recommendStatus;
    }

    public Boolean getHasRecommend()
    {
        return hasRecommend;
    }

    public void setHasRecommend(Boolean hasRecommend)
    {
        this.hasRecommend = hasRecommend;
    }

    public String getShowScope()
    {
        return showScope;
    }

    public void setShowScope(String showScope)
    {
        this.showScope = showScope;
    }

    public Integer getRecommendWeight()
    {
        return recommendWeight;
    }

    public void setRecommendWeight(Integer recommendWeight)
    {
        this.recommendWeight = recommendWeight;
    }

    public String getRecommendExpireAt()
    {
        return recommendExpireAt;
    }

    public void setRecommendExpireAt(String recommendExpireAt)
    {
        this.recommendExpireAt = recommendExpireAt;
    }

    public Integer getSearchWeight()
    {
        return searchWeight;
    }

    public void setSearchWeight(Integer searchWeight)
    {
        this.searchWeight = searchWeight;
    }

    @Override
    public String toString()
    {
        return new ToStringBuilder(this, ToStringStyle.MULTI_LINE_STYLE)
                .append("workId", getWorkId())
                .append("title", getTitle())
                .append("authorId", getAuthorId())
                .append("authorName", getAuthorName())
                .append("workType", getWorkType())
                .append("status", getStatus())
                .append("tradeEnabled", getTradeEnabled())
                .append("extJson", getExtJson())
                .append("viewCount", getViewCount())
                .append("wordCount", getWordCount())
                .append("episodeCount", getEpisodeCount())
                .append("createBy", getCreateBy())
                .append("createTime", getCreateTime())
                .append("updateBy", getUpdateBy())
                .append("updateTime", getUpdateTime())
                .append("remark", getRemark())
                .toString();
    }
}
