package com.smartscript.platform.content.domain;

import java.util.Date;

/**
 * AI skill 用户级定制元信息（E 模块）
 *
 * 依据：云端 script_platform_dev 库 sys_ai_skill_user 表。
 *
 * 一行代表「某用户定制过某个基线 skill」。用户的实际改动存在
 * {@link AiSkillUserFile}，本表只记录定制关系与首次定制时的基线指纹
 * （baseHash），用于提示「公司原版已更新」。
 *
 * @author xiangsipeng
 */
public class AiSkillUser
{
    /** 主键 */
    private Long id;

    /** 用户 ID */
    private Long userId;

    /** 基线 skill ID（sys_ai_skill.id） */
    private Long skillId;

    /** 首次定制时基线内容的 SHA-256 */
    private String baseHash;

    /** 创建时间 */
    private Date createTime;

    /** 最后修改时间 */
    private Date updateTime;

    public Long getId()
    {
        return id;
    }

    public void setId(Long id)
    {
        this.id = id;
    }

    public Long getUserId()
    {
        return userId;
    }

    public void setUserId(Long userId)
    {
        this.userId = userId;
    }

    public Long getSkillId()
    {
        return skillId;
    }

    public void setSkillId(Long skillId)
    {
        this.skillId = skillId;
    }

    public String getBaseHash()
    {
        return baseHash;
    }

    public void setBaseHash(String baseHash)
    {
        this.baseHash = baseHash;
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