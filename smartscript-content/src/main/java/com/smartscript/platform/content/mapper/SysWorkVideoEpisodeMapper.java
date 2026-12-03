package com.smartscript.platform.content.mapper;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;
import com.smartscript.platform.content.domain.SysWorkVideoEpisode;

/**
 * 成片分集 数据层
 *
 * 集是由剧本章节与分镜派生的结构，没有历史价值，
 * 同步分镜时整批物理删除后重建。
 *
 * @author smartscript
 */
public interface SysWorkVideoEpisodeMapper
{
    /** 视频下全部集，按集号升序。 */
    List<SysWorkVideoEpisode> selectEpisodesByVideoId(@Param("videoId") Long videoId);

    /** 视频下全部集（驼峰别名 Map），供详情接口直接返回。 */
    List<Map<String, Object>> selectEpisodeRowsByVideoId(@Param("videoId") Long videoId);

    /** 物理删除视频下全部集。 */
    int deleteEpisodesByVideoId(@Param("videoId") Long videoId);

    /** 批量插入集。 */
    int batchInsertEpisodes(@Param("episodes") List<SysWorkVideoEpisode> episodes);
}
