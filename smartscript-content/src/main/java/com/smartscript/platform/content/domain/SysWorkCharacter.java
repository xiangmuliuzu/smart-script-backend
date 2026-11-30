package com.smartscript.platform.content.domain;

import java.util.Date;

/**
 * 作品角色与头像绑定对象 sys_work_character
 *
 * 职责：承载「作品中的人物 + 其动漫卡通头像」这一权威绑定关系。
 * AI 创作台账 sys_work_ledger.characters 仍是创作上下文（自由文本、增量合并），
 * 首次进入角色头像页时按「姓名：」解析导入本表；之后以本表为准：
 *   - 台账新增姓名 → 本表补一条（INSERT IGNORE，按 work_id + name 去重）；
 *   - 台账改名/删除 → 旧记录置 status='1' 保留，头像不丢，列表不再展示。
 *
 * 说明：头像只存 URL，不存图片本体；预设头像的 URL 指向只读图片接口，
 * 上传头像的 URL 指向 /profile 存储。
 *
 * @author smartscript
 */
public class SysWorkCharacter
{
    /** 角色ID */
    private Long characterId;

    /** 作品ID */
    private Long workId;

    /** 姓名（与台账「姓名：」一致） */
    private String name;

    /** 别名 / 称号 */
    private String alias;

    /** 角色类型：主角 / 配角 / 反派，可空 */
    private String roleType;

    /** 人物简介：台账「姓名：」后的描述，作者可编辑 */
    private String intro;

    /** 头像地址；空表示未设置 */
    private String avatarUrl;

    /** 头像来源：preset（预置库）/ upload（作者上传） */
    private String avatarSource;

    /** 排序（主角优先，其次台账出现顺序） */
    private Integer sortNo;

    /** 状态：0 启用，1 停用（改名 / 删除留痕） */
    private String status;

    private Date createTime;

    private Date updateTime;

    public Long getCharacterId()
    {
        return characterId;
    }

    public void setCharacterId(Long characterId)
    {
        this.characterId = characterId;
    }

    public Long getWorkId()
    {
        return workId;
    }

    public void setWorkId(Long workId)
    {
        this.workId = workId;
    }

    public String getName()
    {
        return name;
    }

    public void setName(String name)
    {
        this.name = name;
    }

    public String getAlias()
    {
        return alias;
    }

    public void setAlias(String alias)
    {
        this.alias = alias;
    }

    public String getRoleType()
    {
        return roleType;
    }

    public void setRoleType(String roleType)
    {
        this.roleType = roleType;
    }

    public String getIntro()
    {
        return intro;
    }

    public void setIntro(String intro)
    {
        this.intro = intro;
    }

    public String getAvatarUrl()
    {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl)
    {
        this.avatarUrl = avatarUrl;
    }

    public String getAvatarSource()
    {
        return avatarSource;
    }

    public void setAvatarSource(String avatarSource)
    {
        this.avatarSource = avatarSource;
    }

    public Integer getSortNo()
    {
        return sortNo;
    }

    public void setSortNo(Integer sortNo)
    {
        this.sortNo = sortNo;
    }

    public String getStatus()
    {
        return status;
    }

    public void setStatus(String status)
    {
        this.status = status;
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
