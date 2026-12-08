package com.smartscript.platform.content.service;

import java.util.List;
import java.util.Map;

import org.springframework.web.multipart.MultipartFile;

import com.smartscript.platform.content.dto.AppWorkVideoCreateDto;
import com.smartscript.platform.content.dto.AppWorkVideoPromptDto;
import com.smartscript.platform.content.dto.AppWorkVideoUpdateDto;
import com.smartscript.platform.content.dto.AppWorkVideoUploadDto;

/** 创作者视频目录服务。 */
public interface IAppWorkVideoService
{
    List<Map<String, Object>> listVideos(Long ownerId, String keyword, String status);

    /** 按作品聚合的视频合集列表。 */
    List<Map<String, Object>> listCollections(Long ownerId, String keyword, String status);

    /** 单个合集：作品信息、视频列表与统计。 */
    Map<String, Object> getCollectionDetail(Long ownerId, Long workId);

    /** 作品对外公开的视频（审核通过/已发布且成片可用），游客可读。 */
    List<Map<String, Object>> listPublishedVideos(Long workId);

    /** 某部剧本的 AI 生成视频记录（含所用模型、时长与结果）。 */
    List<Map<String, Object>> listGenerationRecords(Long ownerId, Long workId);

    Map<String, Object> videoStatistics(Long ownerId);

    /** 生成视频可选的模型（启用的 video 模型，含免费额度与计费说明）。 */
    List<Map<String, Object>> listVideoModels();

    Map<String, Object> createVideo(Long ownerId, AppWorkVideoCreateDto form);

    /** 自由创作视频：不关联剧本、分镜与人物资产，只按提示词生成。 */
    Map<String, Object> createPromptVideo(Long ownerId, AppWorkVideoPromptDto form);

    /** 创作者上传自有成片：归入剧本（可分镜可不分镜），直接可提交审核。 */
    Map<String, Object> createUploadedVideo(Long ownerId, AppWorkVideoUploadDto form, MultipartFile file);

    Map<String, Object> getVideoDetail(Long ownerId, Long videoId);

    Map<String, Object> updateVideo(Long ownerId, Long videoId, AppWorkVideoUpdateDto form);

    void deleteVideo(Long ownerId, Long videoId);

    Map<String, Object> syncVideo(Long ownerId, Long videoId);

    Map<String, Object> publishVideo(Long ownerId, Long videoId);

    Map<String, Object> offlineVideo(Long ownerId, Long videoId);

    Map<String, Object> submitReview(Long ownerId, Long videoId);

    List<Map<String, Object>> listReviewRecords(Long ownerId, Long videoId);
}
