package com.smartscript.platform.content.domain;

import java.util.Date;

/**
 * AI skill 用户级单文件覆盖（E 模块）
 *
 * 依据：云端 script_platform_dev 库 sys_ai_skill_user_file 表。
 *
 * 只存用户实际改过的文件；未改的文件仍然读 sys_ai_skill 的基线内容。
 * file_path 与基线 file_tree 的 {@code @@@FILE:路径@@@} 完全一致。
 *
 * @author xiangsipeng
 */
public class AiSkillUserFile
{
    /** 主键 */
    private Long id;

    /** 用户 ID */
    private Long userId;

    /** 基线 skill ID（sys_ai_skill.id） */
    private Long skillId;

    /** 相对路径（与基线 file_tree 的路径一致） */
    private String filePath;

    /** 用户保存的文件全文 */
    private String content;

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

    public String getFilePath()
    {
        return filePath;
    }

    public void setFilePath(String filePath)
    {
        this.filePath = filePath;
    }

    public String getContent()
    {
        return content;
    }

    public void setContent(String content)
    {
        this.content = content;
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