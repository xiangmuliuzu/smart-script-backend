package com.smartscript.platform.content.service;

import java.util.List;
import java.util.Map;

import com.smartscript.platform.content.dto.AppWorkVideoCreateDto;
import com.smartscript.platform.content.dto.AppWorkVideoUpdateDto;

/** 创作者视频目录服务。 */
public interface IAppWorkVideoService
{
    List<Map<String, Object>> listVideos(Long ownerId, String keyword, String status);

    /** 按作品聚合的视频合集列表。 */
    List<Map<String, Object>> listCollections(Long ownerId, String keyword, String status);

    /** 单个合集：作品信息、视频列表与统计。 */
    Map<String, Object> getCollectionDetail(Long ownerId, Long workId);

    Map<String, Object> videoStatistics(Long ownerId);

    Map<String, Object> createVideo(Long ownerId, AppWorkVideoCreateDto form);

    Map<String, Object> getVideoDetail(Long ownerId, Long videoId);

    Map<String, Object> updateVideo(Long ownerId, Long videoId, AppWorkVideoUpdateDto form);

    void deleteVideo(Long ownerId, Long videoId);

    Map<String, Object> syncVideo(Long ownerId, Long videoId);

    Map<String, Object> publishVideo(Long ownerId, Long videoId);

    Map<String, Object> offlineVideo(Long ownerId, Long videoId);

    Map<String, Object> submitReview(Long ownerId, Long videoId);

    List<Map<String, Object>> listReviewRecords(Long ownerId, Long videoId);
}
