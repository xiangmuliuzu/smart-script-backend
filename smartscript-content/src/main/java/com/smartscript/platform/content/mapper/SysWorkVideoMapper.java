package com.smartscript.platform.content.mapper;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;
import com.smartscript.platform.content.domain.SysWorkVideo;

/**
 * 创作者成片 数据层
 *
 * 依据：sql/smartscript_full_init.sql 的 sys_work_video。
 * 成片是独立聚合，所有查询一律带 is_deleted = 0 与 owner_id 归属过滤。
 *
 * @author smartscript
 */
public interface SysWorkVideoMapper
{
    /** 按主键查实体，不区分归属（归属校验由 service 做）。 */
    SysWorkVideo selectVideoById(@Param("videoId") Long videoId);

    /** 单行详情（含关联剧本标题），列名为驼峰别名，供接口返回。 */
    Map<String, Object> selectVideoRowById(@Param("videoId") Long videoId);

    /** 当前用户视频列表（含关联剧本标题），支持关键词与状态筛选。 */
    List<Map<String, Object>> selectVideoRows(@Param("ownerId") Long ownerId,
                                              @Param("keyword") String keyword,
                                              @Param("status") String status);

    /** 新增视频，回填自增主键。 */
    int insertVideo(SysWorkVideo video);

    /** 按字段非空更新视频。 */
    int updateVideo(SysWorkVideo video);

    /** 存量视频镜头归属回填：补齐 shot_no/shot_text（只在为空时更新，避免覆盖新数据）。 */
    int updateShotAssignment(@Param("videoId") Long videoId,
                             @Param("shotNo") Integer shotNo,
                             @Param("shotText") String shotText);

    /** 软删。 */
    int softDeleteVideo(@Param("videoId") Long videoId);

    /** 原子占位：只有状态可提交时才会置为审核中，返回受影响行数。 */
    int updateStatusIfSubmittable(@Param("videoId") Long videoId);

    /** 统计指定前缀的业务编号数量，用于生成当日序号。 */
    int countByNoPrefix(@Param("prefix") String prefix);

    /** 当前用户统计：成片 / 制作中 / 待审核 / 总时长。 */
    Map<String, Object> selectStatistics(@Param("ownerId") Long ownerId);

    /** 当前用户的视频合集（按剧本聚合），支持关键词与状态筛选。 */
    List<Map<String, Object>> selectCollectionRows(@Param("ownerId") Long ownerId,
                                                   @Param("keyword") String keyword,
                                                   @Param("status") String status);

    /** 一个合集内的全部视频（含来源分镜信息）。 */
    List<Map<String, Object>> selectCollectionVideos(@Param("workId") Long workId);

    /** 作品对外公开的视频：仅审核通过/已发布且成片可用。 */
    List<Map<String, Object>> selectPublishedVideos(@Param("workId") Long workId);

    /** 合集统计：视频数、已生成、审核中、已发布、总时长。 */
    Map<String, Object> selectCollectionSummary(@Param("workId") Long workId);

    /** AI 生成记录：每条视频的生成时间、所用模型、时长与结果。 */
    List<Map<String, Object>> selectGenerationRecords(@Param("workId") Long workId);

    /** 待轮询的生成任务（queued/running）。 */
    List<SysWorkVideo> selectPendingGenerations(@Param("limit") int limit);
}
