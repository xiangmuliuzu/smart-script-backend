package com.smartscript.platform.content.dto;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.smartscript.platform.content.domain.WorkLicensePrice;

/**
 * 书城作品（App 侧只读下发对象）。
 *
 * 依据：云端 script_platform_dev 库 sys_work 表（附件5.1 表3-14）。
 * 字段裁剪：只下发 App 展示所需字段，不下发内部字段
 * （ext_json / reject_reason / reviewer_id / review_time / is_deleted / 若依审计字段）。
 *
 * 列表与详情共用本对象：列表仅下发展示所需字段，详情在此基础上补充。
 *
 * @author xiangsipeng
 */
public class AppWorkDto
{
    /** 作品ID */
    private Long workId;

    /** 作品标题 */
    private String title;

    /** 封面地址 */
    private String cover;

    /** 作者ID */
    private Long authorId;

    /** 作者昵称（JOIN sys_user.nick_name） */
    private String authorName;

    /** 作者头像（JOIN sys_user.avatar）；未设置时为空 */
    private String authorAvatar;

    /** 标签集合（sys_work_tag 关联 sys_tag，仅含启用标签，按 sort 排序） */
    private List<AppTagDto> tags;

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

    /** 作者自定义的授权定价档位（详情下发，列表为空） */
    private List<WorkLicensePrice> licensePrices;

    /** 交易类型 */
    private String tradeType;

    /** 是否开启交易（0=否 1=是） */
    private String tradeEnabled;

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

    /**
     * 可试读（作者标记的免费）章节数。
     *
     * 派生字段，非库中列：sys_work_chapter 中 status='0' 且 is_free='1' 的章节数。
     * 作品级「试读」展示需与本值合并判定——sys_work.preview_enabled/preview_episodes
     * 当前无任何写入方，只认这两列会恒显示「未开启试读」。
     */
    private Integer freeChapterCount;

    /** 状态（书城只下发 on_shelf） */
    private String status;

    /** 是否有版权（0=否 1=是） */
    private String isCopyrighted;

    /** 作品详情派生字段：registered / unregistered。 */
    private String copyrightRegistrationStatus;

    public String getCopyrightRegistrationStatus()
    {
        return copyrightRegistrationStatus;
    }

    public void setCopyrightRegistrationStatus(String copyrightRegistrationStatus)
    {
        this.copyrightRegistrationStatus = copyrightRegistrationStatus;
    }

    /**
     * 已签发的版权证书编号（sys_copyright_cert.status='issued'，取最近一次）。
     * 仅作品详情下发，列表为空；非空即代表该作品已登记版权。
     * 不使用 sys_work.is_copyrighted：该列无业务写入方，存量与证书不一致。
     *
     * 与 copyrightRegistrationStatus 并存：前者给前端直接展示证书编号，
     * 后者是「已登记/未登记」的派生标记，两者都由同一批版权表推导。
     */
    private String copyrightCertNo;

    /**
     * 作品角色（人物介绍）。
     *
     * 仅作品详情下发，列表为空；只包含已设置头像的启用角色，
     * 数据来自 sys_work_character，由 AppBookstoreServiceImpl 在详情路径填充。
     */
    private List<AppWorkCharacterDto> characters;

    /** 质量等级 */
    private String qualityLevel;

    /** 浏览量 */
    private Integer viewCount;

    /** 收藏量 */
    private Integer favoriteCount;

    /** 销量 */
    private Integer saleCount;

    /** 评分 */
    private BigDecimal rating;

    /** 上架时间（sys_work.create_time） */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;

    public AppWorkDto()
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

    public String getAuthorName()
    {
        return authorName;
    }

    public void setAuthorName(String authorName)
    {
        this.authorName = authorName;
    }

    public String getAuthorAvatar()
    {
        return authorAvatar;
    }

    public void setAuthorAvatar(String authorAvatar)
    {
        this.authorAvatar = authorAvatar;
    }

    public List<AppTagDto> getTags()
    {
        return tags;
    }

    public void setTags(List<AppTagDto> tags)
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

    public Integer getFreeChapterCount()
    {
        return freeChapterCount;
    }

    public void setFreeChapterCount(Integer freeChapterCount)
    {
        this.freeChapterCount = freeChapterCount;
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

    public String getCopyrightCertNo()
    {
        return copyrightCertNo;
    }

    public void setCopyrightCertNo(String copyrightCertNo)
    {
        this.copyrightCertNo = copyrightCertNo;
    }

    public List<AppWorkCharacterDto> getCharacters()
    {
        return characters;
    }

    public void setCharacters(List<AppWorkCharacterDto> characters)
    {
        this.characters = characters;
    }

    public String getQualityLevel()
    {
        return qualityLevel;
    }

    public void setQualityLevel(String qualityLevel)
    {
        this.qualityLevel = qualityLevel;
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

    public Date getCreateTime()
    {
        return createTime;
    }

    public void setCreateTime(Date createTime)
    {
        this.createTime = createTime;
    }
}
