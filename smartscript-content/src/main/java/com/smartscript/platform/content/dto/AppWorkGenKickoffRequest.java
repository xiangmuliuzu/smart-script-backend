package com.smartscript.platform.content.dto;

/**
 * AI 起稿后一键生成整季的提交参数。
 *
 * episodes 为目标集数（1–50）；model / genre / userPrompt 为空时用起稿时保存的设定。
 *
 * @author smartscript
 */
public class AppWorkGenKickoffRequest
{
    /** 目标集数（1–50） */
    private Integer episodes;

    /** 模型（渠道模型名，可空） */
    private String model;

    /** 题材（可空） */
    private String genre;

    /** 用户要求（可空） */
    private String userPrompt;

    public Integer getEpisodes()
    {
        return episodes;
    }

    public void setEpisodes(Integer episodes)
    {
        this.episodes = episodes;
    }

    public String getModel()
    {
        return model;
    }

    public void setModel(String model)
    {
        this.model = model;
    }

    public String getGenre()
    {
        return genre;
    }

    public void setGenre(String genre)
    {
        this.genre = genre;
    }

    public String getUserPrompt()
    {
        return userPrompt;
    }

    public void setUserPrompt(String userPrompt)
    {
        this.userPrompt = userPrompt;
    }
}
