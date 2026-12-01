package com.smartscript.platform.content.service.impl;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import com.smartscript.platform.content.domain.WorkGenEpisode;

class BatchKickoffTest
{
    @Test
    void parseCardsSplitsByEpisodeHeading()
    {
        String text = """
                第1集：旧照片
                开场承接：开篇，无前情
                本集事件：女主在旧物箱里翻出一张合影
                冲突与推进：照片背面写着十年前失踪的日期
                结果或反转：她决定去老宅查证
                结尾钩子：老宅门口站着一个不该出现的人
                本集出场：林昭、顾星宇

                第2集：雨夜老宅
                开场承接：上集停在老宅门口，本集从她抬手敲门接起，相隔十分钟
                本集事件：老宅里出现了上集照片里的男人
                冲突与推进：男人否认认识她
                结果或反转：她发现男人的手表停在十年前
                结尾钩子：男人叫出了她的小名
                本集出场：林昭、顾星宇
                """;
        List<WorkGenEpisode> episodes = BatchKickoffService.parseCards(text, 2);
        assertEquals(2, episodes.size());
        assertEquals(1, episodes.get(0).getNo());
        assertEquals("旧照片", episodes.get(0).getTitle());
        assertTrue(episodes.get(0).getCard().contains("本集事件：女主在旧物箱里"));
        assertEquals(2, episodes.get(1).getNo());
        assertEquals("雨夜老宅", episodes.get(1).getTitle());
        assertTrue(episodes.get(1).getCard().contains("结尾钩子：男人叫出了她的小名"));
        assertFalse(episodes.get(1).getCard().contains("第2集：雨夜老宅"));
    }

    @Test
    void parseCardsRejectsMissingEpisode()
    {
        String text = """
                第1集：开头
                开场承接：开篇，无前情
                本集事件：一件事
                第3集：跳号
                开场承接：接上集
                本集事件：另一件事
                """;
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> BatchKickoffService.parseCards(text, 3));
        assertTrue(error.getMessage().contains("第 2 集"));
    }

    @Test
    void parseCardsRequiresAllEpisodesUpToTarget()
    {
        String text = """
                第1集：开头
                开场承接：开篇，无前情
                本集事件：一件事
                """;
        assertThrows(IllegalStateException.class, () -> BatchKickoffService.parseCards(text, 2));
        assertEquals(1, BatchKickoffService.parseCards(text, 1).size());
    }
}
