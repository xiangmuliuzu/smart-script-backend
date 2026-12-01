package com.smartscript.platform.content.domain;

/**
 * 预置动漫头像库对象 sys_avatar_preset
 *
 * 由运营维护（PC 管理端在 P2 接入），App 头像选择器的「预置头像」tab 读取启用项。
 * url 指向内置只读图片接口 /api/v1/content/avatar-presets/{code}/image，
 * 图片本体随代码打包在 classpath 的 avatar-preset 目录，不依赖外部存储。
 *
 * @author smartscript
 */
public class SysAvatarPreset
{
    /** 预置头像ID */
    private Long presetId;

    /** 素材编码（唯一，对应 classpath 图片文件名） */
    private String code;

    /** 展示名，如「青衫少年」 */
    private String name;

    /** 分类：gufeng 古风 / xiaoyuan 校园 / xuanhuan 玄幻 */
    private String category;

    /** 头像地址 */
    private String url;

    /** 排序 */
    private Integer sortNo;

    /** 状态：0 启用，1 停用 */
    private String status;

    public Long getPresetId()
    {
        return presetId;
    }

    public void setPresetId(Long presetId)
    {
        this.presetId = presetId;
    }

    public String getCode()
    {
        return code;
    }

    public void setCode(String code)
    {
        this.code = code;
    }

    public String getName()
    {
        return name;
    }

    public void setName(String name)
    {
        this.name = name;
    }

    public String getCategory()
    {
        return category;
    }

    public void setCategory(String category)
    {
        this.category = category;
    }

    public String getUrl()
    {
        return url;
    }

    public void setUrl(String url)
    {
        this.url = url;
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
}
