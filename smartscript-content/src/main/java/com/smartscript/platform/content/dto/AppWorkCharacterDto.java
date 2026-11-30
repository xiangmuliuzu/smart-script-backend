package com.smartscript.platform.content.dto;

/**
 * 作品角色（作者设置页 / 读者详情页共用）。
 *
 * 作者侧下发全部启用角色（含未设置头像的），用于选择与更换；
 * 读者侧只下发已设置头像的角色，作为作品详情的「人物介绍」。
 *
 * @author smartscript
 */
public class AppWorkCharacterDto
{
    /** 角色ID */
    private Long characterId;

    /** 姓名 */
    private String name;

    /** 别名 / 称号 */
    private String alias;

    /** 角色类型：主角 / 配角 / 反派，可空 */
    private String roleType;

    /** 人物简介：台账「姓名：」后的描述，作者可编辑 */
    private String intro;

    /** 头像地址；空表示未设置 */
    private String avatarUrl;

    /** 头像来源：preset / upload */
    private String avatarSource;

    public Long getCharacterId()
    {
        return characterId;
    }

    public void setCharacterId(Long characterId)
    {
        this.characterId = characterId;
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
}
