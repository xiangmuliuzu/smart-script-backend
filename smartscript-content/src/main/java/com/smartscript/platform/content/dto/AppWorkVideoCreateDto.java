package com.smartscript.platform.content.dto;

import java.util.List;

/** 创作者新建视频的入参：按单个分镜生成一条视频。 */
public class AppWorkVideoCreateDto
{
    private String title;
    private String summary;
    private Long storyboardId;

    /** 来源镜头号（分镜内从 1 起，可选；空则整段分镜生成，兼容旧入口）。 */
    private Integer shotNo;

    /** 视频模型标识（可选；空则用视觉模型目录里的默认视频模型）。 */
    private String model;

    /** 用户可改的生成提示词（可选；空则用本地模板「分镜内容 + 章节」）。 */
    private String prompt;

    /** 选用的人物资产（可选；取角色库里的 characterId，用于锁定出镜人物）。 */
    private List<Long> characterIds;

    /** 选用道具资产（可选；物品无独立 ID，按作品资产里的名称传入，用于锁定出境道具）。 */
    private List<String> itemNames;

    public String getPrompt()
    {
        return prompt;
    }

    public void setPrompt(String prompt)
    {
        this.prompt = prompt;
    }

    public List<Long> getCharacterIds()
    {
        return characterIds;
    }

    public void setCharacterIds(List<Long> characterIds)
    {
        this.characterIds = characterIds;
    }

    public List<String> getItemNames()
    {
        return itemNames;
    }

    public void setItemNames(List<String> itemNames)
    {
        this.itemNames = itemNames;
    }

    public String getModel()
    {
        return model;
    }

    public void setModel(String model)
    {
        this.model = model;
    }

    public String getTitle()
    {
        return title;
    }

    public void setTitle(String title)
    {
        this.title = title;
    }

    public String getSummary()
    {
        return summary;
    }

    public void setSummary(String summary)
    {
        this.summary = summary;
    }

    public Long getStoryboardId()
    {
        return storyboardId;
    }

    public void setStoryboardId(Long storyboardId)
    {
        this.storyboardId = storyboardId;
    }

    public Integer getShotNo()
    {
        return shotNo;
    }

    public void setShotNo(Integer shotNo)
    {
        this.shotNo = shotNo;
    }
}
