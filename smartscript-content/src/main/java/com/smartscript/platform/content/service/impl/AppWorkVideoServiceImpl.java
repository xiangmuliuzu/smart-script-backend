package com.smartscript.platform.content.service.impl;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.domain.SysWorkChapter;
import com.smartscript.platform.content.domain.SysWorkReviewRecord;
import com.smartscript.platform.content.domain.SysWorkStoryboard;
import com.smartscript.platform.content.domain.SysWorkVideo;
import com.smartscript.platform.content.domain.SysWorkVideoVersion;
import com.smartscript.platform.content.domain.VisualModel;
import com.smartscript.platform.content.dto.AppWorkVideoCreateDto;
import com.smartscript.platform.content.dto.AppWorkVideoPromptDto;
import com.smartscript.platform.content.dto.AppWorkVideoUpdateDto;
import com.smartscript.platform.content.dto.AppWorkVideoUploadDto;
import com.smartscript.platform.content.exception.AiServiceUnavailableException;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.content.mapper.SysWorkChapterMapper;
import com.smartscript.platform.content.mapper.SysWorkReviewRecordMapper;
import com.smartscript.platform.content.mapper.SysWorkStoryboardMapper;
import com.smartscript.platform.content.mapper.SysWorkVideoMapper;
import com.smartscript.platform.content.mapper.SysWorkVideoVersionMapper;
import com.smartscript.platform.content.mapper.SysWorkCharacterMapper;
import com.smartscript.platform.content.domain.SysWorkCharacter;
import com.smartscript.platform.content.service.IAppWorkVideoService;
import com.smartscript.platform.content.service.IVisualModelService;
import com.smartscript.platform.content.service.VideoAssetStorage;
import com.smartscript.platform.content.service.VideoGenerationClient;

/**
 * 创作者视频合集服务。
 *
 * 一条视频由一个分镜生成；同一作品的视频按 work_id 聚合成合集，
 * 每条视频独立提交审核、独立发布，合集只负责分组展示。
 */
@Service
public class AppWorkVideoServiceImpl implements IAppWorkVideoService
{
    private static final int MIN_VIDEO_SECONDS = 5;

    private static final double CHARS_PER_SECOND = 3.5;

    /** 万相文生视频单条 prompt 上限 800 字，留出前缀余量。 */
    private static final int MAX_PROMPT_CHARS = 700;

    private final SysWorkVideoMapper videoMapper;
    private final SysWorkVideoVersionMapper versionMapper;
    private final SysContentWorkMapper workMapper;
    private final SysWorkStoryboardMapper storyboardMapper;
    private final SysWorkChapterMapper chapterMapper;
    private final SysWorkReviewRecordMapper reviewRecordMapper;
    private final VideoGenerationClient generationClient;
    private final IVisualModelService visualModelService;
    private final VideoAssetStorage videoAssetStorage;
    private final SysWorkCharacterMapper characterMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AppWorkVideoServiceImpl(SysWorkVideoMapper videoMapper,
            SysWorkVideoVersionMapper versionMapper,
            SysContentWorkMapper workMapper,
            SysWorkStoryboardMapper storyboardMapper,
            SysWorkChapterMapper chapterMapper,
            SysWorkReviewRecordMapper reviewRecordMapper,
            VideoGenerationClient generationClient,
            IVisualModelService visualModelService,
            VideoAssetStorage videoAssetStorage,
            SysWorkCharacterMapper characterMapper)
    {
        this.videoMapper = videoMapper;
        this.versionMapper = versionMapper;
        this.workMapper = workMapper;
        this.storyboardMapper = storyboardMapper;
        this.chapterMapper = chapterMapper;
        this.reviewRecordMapper = reviewRecordMapper;
        this.generationClient = generationClient;
        this.visualModelService = visualModelService;
        this.videoAssetStorage = videoAssetStorage;
        this.characterMapper = characterMapper;
    }

    @Override
    public List<Map<String, Object>> listVideos(Long ownerId, String keyword, String status)
    {
        List<Map<String, Object>> rows = videoMapper.selectVideoRows(ownerId, keyword, status);
        backfillShotAssignments(rows);
        return rows;
    }

    @Override
    public List<Map<String, Object>> listCollections(Long ownerId, String keyword, String status)
    {
        return videoMapper.selectCollectionRows(ownerId, keyword, status);
    }

    @Override
    public Map<String, Object> getCollectionDetail(Long ownerId, Long workId)
    {
        requireOwnWork(ownerId, workId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("work", workSummary(workId));
        List<Map<String, Object>> videos = videoMapper.selectCollectionVideos(workId);
        backfillShotAssignments(videos);
        data.put("videos", videos);
        data.put("stats", collectionStats(workId));
        return data;
    }

    @Override
    public List<Map<String, Object>> listPublishedVideos(Long workId)
    {
        if (workId == null)
        {
            return new ArrayList<>();
        }
        return videoMapper.selectPublishedVideos(workId);
    }

    @Override
    public List<Map<String, Object>> listGenerationRecords(Long ownerId, Long workId)
    {
        requireOwnWork(ownerId, workId);
        return videoMapper.selectGenerationRecords(workId);
    }

    @Override
    public Map<String, Object> videoStatistics(Long ownerId)
    {
        Map<String, Object> raw = videoMapper.selectStatistics(ownerId);
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("finishedCount", toInt(raw == null ? null : raw.get("finishedCount")));
        stats.put("producingCount", toInt(raw == null ? null : raw.get("producingCount")));
        stats.put("reviewingCount", toInt(raw == null ? null : raw.get("reviewingCount")));
        stats.put("totalDurationSeconds", toLong(raw == null ? null : raw.get("totalDurationSeconds")));
        return stats;
    }

    @Override
    @Transactional
    public Map<String, Object> createVideo(Long ownerId, AppWorkVideoCreateDto form)
    {
        if (form == null || form.getStoryboardId() == null)
        {
            throw new IllegalArgumentException("请选择一个分镜");
        }
        SysWorkStoryboard storyboard = storyboardMapper.selectById(form.getStoryboardId());
        if (storyboard == null)
        {
            throw new IllegalArgumentException("分镜不存在");
        }
        requireOwnWork(ownerId, storyboard.getWorkId());

        // 先校验所选模型，避免模型不可用时留下一条落库记录。
        VisualModel chosenModel = visualModelService.resolveVideoModel(form.getModel());

        String title = form.getTitle() == null ? "" : form.getTitle().trim();

        // 镜头级生成：指定镜头号时只取该镜内容，并快照到视频上（分镜后续改字不影响已生成视频）。
        Integer shotNo = form.getShotNo();
        String shotText = null;
        if (shotNo != null)
        {
            List<String> shots = parseShots(storyboard.getContent());
            if (shotNo < 1 || shotNo > shots.size())
            {
                throw new IllegalArgumentException("镜头号超出该分镜范围（共 " + shots.size() + " 镜）");
            }
            shotText = shots.get(shotNo - 1);
        }
        if (title.isEmpty())
        {
            String chapterTitle = storyboard.getChapterTitle();
            title = chapterTitle == null || chapterTitle.isBlank() ? "分镜视频" : chapterTitle.trim();
            if (shotNo != null)
            {
                title = title + "·镜头" + shotNo;
            }
        }

        SysWorkVideo video = new SysWorkVideo();
        video.setVideoNo(nextVideoNo());
        video.setWorkId(storyboard.getWorkId());
        video.setSourceStoryboardId(storyboard.getStoryboardId());
        video.setSourceChapterId(storyboard.getChapterId());
        video.setShotNo(shotNo);
        video.setShotText(shotText);
        video.setOwnerId(ownerId);
        video.setTitle(title);
        video.setSummary(form.getSummary());
        video.setStatus("draft");
        video.setDurationSeconds(resolveDurationSeconds(chosenModel, shotText != null ? shotText : storyboard.getContent()));
        video.setGenerationStatus("submitting");
        video.setIsDeleted(0);
        videoMapper.insertVideo(video);

        // 用户自定义提示词与选用的人物资产随视频保存，提交生成时拼进 prompt。
        String customPrompt = form.getPrompt() == null ? "" : form.getPrompt().trim();
        String castLine = characterLine(storyboard.getWorkId(), form.getCharacterIds());
        String itemsLine = itemLine(form.getItemNames());
        SysWorkVideoVersion version = writeVersion(video, ownerId, storyboard, null, "按分镜生成", chosenModel, customPrompt, castLine, itemsLine);
        SysWorkVideo patch = new SysWorkVideo();
        patch.setVideoId(video.getVideoId());
        patch.setCurrentVersionId(version.getVersionId());
        videoMapper.updateVideo(patch);
        video.setCurrentVersionId(version.getVersionId());

        submitGeneration(video, buildPrompt(storyboard, customPrompt, castLine, itemsLine, shotText), chosenModel);
        return buildDetail(video);
    }

    @Override
    @Transactional
    public Map<String, Object> createPromptVideo(Long ownerId, AppWorkVideoPromptDto form)
    {
        String customPrompt = form == null || form.getPrompt() == null ? "" : form.getPrompt().trim();
        if (customPrompt.isEmpty())
        {
            throw new IllegalArgumentException("请输入创作提示词");
        }
        customPrompt = truncate(customPrompt, MAX_PROMPT_CHARS);

        // 先校验所选模型，避免模型不可用时留下一条落库记录。
        VisualModel chosenModel = visualModelService.resolveVideoModel(form.getModel());

        String title = form.getTitle() == null ? "" : form.getTitle().trim();
        if (title.isEmpty())
        {
            title = "AI 创作视频";
        }

        SysWorkVideo video = new SysWorkVideo();
        video.setVideoNo(nextVideoNo());
        video.setOwnerId(ownerId);
        video.setTitle(title);
        video.setSummary(form.getSummary());
        video.setStatus("draft");
        video.setDurationSeconds(resolveDurationSeconds(chosenModel, null));
        video.setGenerationStatus("submitting");
        video.setIsDeleted(0);
        videoMapper.insertVideo(video);

        SysWorkVideoVersion version = writeVersion(video, ownerId, null, "prompt", "按提示词创作", chosenModel, customPrompt, null, null);
        SysWorkVideo patch = new SysWorkVideo();
        patch.setVideoId(video.getVideoId());
        patch.setCurrentVersionId(version.getVersionId());
        videoMapper.updateVideo(patch);
        video.setCurrentVersionId(version.getVersionId());

        submitGeneration(video, customPrompt, chosenModel);
        return buildDetail(video);
    }

    @Override
    @Transactional
    public Map<String, Object> createUploadedVideo(Long ownerId, AppWorkVideoUploadDto form, MultipartFile file)
    {
        if (form == null || form.getWorkId() == null)
        {
            throw new IllegalArgumentException("请选择要归入的剧本");
        }
        if (file == null || file.isEmpty())
        {
            throw new IllegalArgumentException("请选择要上传的视频文件");
        }
        requireOwnWork(ownerId, form.getWorkId());

        SysWorkStoryboard storyboard = null;
        if (form.getStoryboardId() != null)
        {
            storyboard = storyboardMapper.selectById(form.getStoryboardId());
            if (storyboard == null)
            {
                throw new IllegalArgumentException("分镜不存在");
            }
            if (!form.getWorkId().equals(storyboard.getWorkId()))
            {
                throw new IllegalArgumentException("分镜不属于该剧本");
            }
        }

        SysWorkChapter chapter = null;
        if (form.getChapterId() != null)
        {
            chapter = chapterMapper.selectChapterMeta(form.getChapterId());
            if (chapter == null)
            {
                throw new IllegalArgumentException("章节不存在");
            }
            if (!form.getWorkId().equals(chapter.getWorkId()))
            {
                throw new IllegalArgumentException("章节不属于该剧本");
            }
            if (storyboard != null && !form.getChapterId().equals(storyboard.getChapterId()))
            {
                throw new IllegalArgumentException("分镜不属于所选章节");
            }
        }

        String title = form.getTitle() == null ? "" : form.getTitle().trim();
        if (title.isEmpty())
        {
            title = titleFromFilename(file);
        }

        SysWorkVideo video = new SysWorkVideo();
        video.setVideoNo(nextVideoNo());
        video.setWorkId(form.getWorkId());
        video.setSourceStoryboardId(storyboard == null ? null : storyboard.getStoryboardId());
        video.setSourceChapterId(storyboard != null ? storyboard.getChapterId()
                : (chapter == null ? null : chapter.getChapterId()));
        video.setOwnerId(ownerId);
        video.setTitle(title);
        video.setSummary(form.getSummary());
        video.setStatus("draft");
        video.setGenerationStatus("succeeded");
        video.setTotalSize(file == null ? null : file.getSize());
        if (form.getDurationSeconds() != null && form.getDurationSeconds() > 0)
        {
            video.setDurationSeconds(form.getDurationSeconds());
        }
        video.setIsDeleted(0);
        videoMapper.insertVideo(video);

        String videoUrl;
        try
        {
            videoUrl = videoAssetStorage.storeUpload(video.getVideoId(), file);
        }
        catch (IOException e)
        {
            throw new IllegalStateException("视频上传失败，请稍后重试", e);
        }

        SysWorkVideoVersion version = writeVersion(video, ownerId, storyboard, "upload", "本地上传", null, null, null, null);
        SysWorkVideo patch = new SysWorkVideo();
        patch.setVideoId(video.getVideoId());
        patch.setVideoUrl(videoUrl);
        patch.setCurrentVersionId(version.getVersionId());
        videoMapper.updateVideo(patch);
        video.setVideoUrl(videoUrl);
        video.setCurrentVersionId(version.getVersionId());

        return buildDetail(video);
    }

    private static String titleFromFilename(MultipartFile file)
    {
        String original = file == null ? null : file.getOriginalFilename();
        if (original == null || original.isBlank())
        {
            return "上传视频";
        }
        int dot = original.lastIndexOf('.');
        String name = dot > 0 ? original.substring(0, dot) : original;
        name = name.trim();
        if (name.isEmpty())
        {
            return "上传视频";
        }
        return name.length() <= 100 ? name : name.substring(0, 100);
    }

    @Override
    public Map<String, Object> getVideoDetail(Long ownerId, Long videoId)
    {
        SysWorkVideo video = requireOwnVideo(ownerId, videoId);
        return buildDetail(video);
    }

    @Override
    @Transactional
    public Map<String, Object> updateVideo(Long ownerId, Long videoId, AppWorkVideoUpdateDto form)
    {
        SysWorkVideo existing = requireOwnVideo(ownerId, videoId);
        if ("reviewing".equals(existing.getStatus()))
        {
            throw new IllegalStateException("审核中，不能修改视频");
        }

        SysWorkVideo patch = new SysWorkVideo();
        patch.setVideoId(videoId);
        if (form != null && form.getTitle() != null)
        {
            String title = form.getTitle().trim();
            if (title.isEmpty())
            {
                throw new IllegalArgumentException("视频名称不能为空");
            }
            patch.setTitle(title);
        }
        if (form != null && form.getSummary() != null)
        {
            patch.setSummary(form.getSummary());
        }
        if (form != null && form.getCoverUrl() != null)
        {
            patch.setCoverUrl(form.getCoverUrl());
        }
        videoMapper.updateVideo(patch);
        return getVideoDetail(ownerId, videoId);
    }

    @Override
    @Transactional
    public void deleteVideo(Long ownerId, Long videoId)
    {
        SysWorkVideo video = requireOwnVideo(ownerId, videoId);
        String status = video.getStatus();
        if ("reviewing".equals(status) || "published".equals(status))
        {
            throw new IllegalStateException("审核中或已发布的视频不能删除");
        }
        videoMapper.softDeleteVideo(videoId);
    }

    @Override
    @Transactional
    public Map<String, Object> syncVideo(Long ownerId, Long videoId)
    {
        SysWorkVideo video = requireOwnVideo(ownerId, videoId);
        String status = video.getStatus();
        if ("approved".equals(status) || "published".equals(status))
        {
            throw new IllegalStateException("审核通过后不能同步分镜，请先下架");
        }
        if (!Set.of("draft", "revision", "rejected", "offline").contains(status))
        {
            throw new IllegalStateException("审核中，不能同步分镜");
        }
        if (video.getSourceStoryboardId() == null)
        {
            throw new IllegalStateException("该视频没有来源分镜，无法同步");
        }
        SysWorkStoryboard storyboard = storyboardMapper.selectById(video.getSourceStoryboardId());
        if (storyboard == null)
        {
            throw new IllegalStateException("来源分镜已删除，无法同步");
        }

        // 同步沿用视觉模型目录的默认视频模型。
        VisualModel chosenModel = visualModelService.resolveVideoModel(null);
        video.setDurationSeconds(resolveDurationSeconds(chosenModel, storyboard.getContent()));
        SysWorkVideoVersion version = writeVersion(video, ownerId, storyboard, null, "分镜同步", chosenModel, null, null, null);
        SysWorkVideo patch = new SysWorkVideo();
        patch.setVideoId(videoId);
        patch.setDurationSeconds(video.getDurationSeconds());
        patch.setCurrentVersionId(version.getVersionId());
        patch.setVideoUrl("");
        patch.setGenerationTaskId("");
        patch.setGenerationError("");
        patch.setGenerationStatus("submitting");
        videoMapper.updateVideo(patch);
        video.setDurationSeconds(patch.getDurationSeconds());
        video.setCurrentVersionId(version.getVersionId());
        video.setVideoUrl("");
        video.setGenerationStatus("submitting");

        submitGeneration(video, buildPrompt(storyboard, null, null, null, video.getShotText()), chosenModel);
        return getVideoDetail(ownerId, videoId);
    }

    @Override
    @Transactional
    public Map<String, Object> publishVideo(Long ownerId, Long videoId)
    {
        SysWorkVideo video = requireOwnVideo(ownerId, videoId);
        String status = video.getStatus();
        // 已下架的成片可重新发布，其余状态必须先走审核。
        if (!"approved".equals(status) && !"offline".equals(status))
        {
            throw new IllegalStateException("只有审核通过的视频可以发布");
        }
        if (!"succeeded".equals(video.getGenerationStatus()))
        {
            throw new IllegalStateException("视频尚未生成完成，不能发布");
        }

        SysWorkVideo patch = new SysWorkVideo();
        patch.setVideoId(videoId);
        patch.setStatus("published");
        patch.setPublishedAt(new Date());
        videoMapper.updateVideo(patch);
        return getVideoDetail(ownerId, videoId);
    }

    @Override
    @Transactional
    public Map<String, Object> offlineVideo(Long ownerId, Long videoId)
    {
        SysWorkVideo video = requireOwnVideo(ownerId, videoId);
        if (!"published".equals(video.getStatus()))
        {
            throw new IllegalStateException("只有已发布的视频可以下架");
        }

        SysWorkVideo patch = new SysWorkVideo();
        patch.setVideoId(videoId);
        patch.setStatus("offline");
        videoMapper.updateVideo(patch);
        return getVideoDetail(ownerId, videoId);
    }

    @Override
    @Transactional
    public Map<String, Object> submitReview(Long ownerId, Long videoId)
    {
        SysWorkVideo video = requireOwnVideo(ownerId, videoId);
        if (!"succeeded".equals(video.getGenerationStatus()) || video.getVideoUrl() == null
                || video.getVideoUrl().isBlank())
        {
            throw new IllegalStateException("视频还未生成完成，生成成功后才能提交审核");
        }
        if (!Set.of("draft", "revision", "rejected").contains(video.getStatus()))
        {
            throw new IllegalStateException("当前状态不能提交审核");
        }
        if (reviewRecordMapper.countPendingByTarget("video", videoId) > 0)
        {
            throw new IllegalStateException("视频正在审核中，请勿重复提交");
        }
        // 并发提交时由数据库行锁判胜负：占不到提交状态的那个请求不再写审核记录。
        if (videoMapper.updateStatusIfSubmittable(videoId) == 0)
        {
            throw new IllegalStateException("视频正在审核中，请勿重复提交");
        }

        String prefix = "RV" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        SysWorkReviewRecord record = new SysWorkReviewRecord();
        record.setReviewNo(prefix + String.format("%03d", reviewRecordMapper.countTodayByPrefix(prefix) + 1));
        record.setTargetType("video");
        record.setTargetId(videoId);
        record.setSubmitterId(ownerId);
        record.setStatus("pending");
        record.setReviewResult("pending");
        reviewRecordMapper.insertRecord(record);

        SysWorkVideo patch = new SysWorkVideo();
        patch.setVideoId(videoId);
        patch.setStatus("reviewing");
        patch.setLatestReviewId(record.getReviewId());
        videoMapper.updateVideo(patch);
        return Map.of("reviewId", record.getReviewId());
    }

    @Override
    public List<Map<String, Object>> listReviewRecords(Long ownerId, Long videoId)
    {
        requireOwnVideo(ownerId, videoId);
        return mapReviewRecords(videoId);
    }

    @Override
    public List<Map<String, Object>> listVideoModels()
    {
        return visualModelService.listVideoModelOptions();
    }

    /** 提交视频生成；失败只标记状态，不丢用户刚创建的记录。 */
    private void submitGeneration(SysWorkVideo video, String prompt, VisualModel model)
    {
        SysWorkVideo patch = new SysWorkVideo();
        patch.setVideoId(video.getVideoId());
        try
        {
            String taskId = model == null
                    ? generationClient.submit(prompt)
                    : generationClient.submit(prompt, model.getModelKey(), model.getDefaultSize(),
                            model.getDurationSeconds());
            patch.setGenerationTaskId(taskId);
            patch.setGenerationStatus("queued");
            patch.setGenerationError("");
            video.setGenerationTaskId(taskId);
            video.setGenerationStatus("queued");
            video.setGenerationError(null);
        }
        catch (AiServiceUnavailableException e)
        {
            String message = truncate(e.getMessage(), 500);
            patch.setGenerationStatus("failed");
            patch.setGenerationError(message);
            video.setGenerationStatus("failed");
            video.setGenerationError(message);
        }
        videoMapper.updateVideo(patch);
    }

    private static final Pattern SHOT_MARKER =
            Pattern.compile("^\\s*(?:镜号|镜头|[Ss]hot)?\\s*0*\\d{1,3}(?:\\s.*|[｜|:.、].*|)$");

    /**
     * 按镜号切分分镜纯文本：只在镜头标记处起新镜，标记前的表头丢弃，字段行归属当前镜。
     * 无任何镜号标记时回退逐行一镜（与前端解析口径一致）。镜头号按出现顺序从 1 起。
     */
    private static List<String> parseShots(String content)
    {
        List<String> shots = new ArrayList<>();
        if (content == null)
        {
            return shots;
        }
        String plain = content.replaceAll("<[^>]+>", " ");
        for (String raw : plain.split("\\r?\\n"))
        {
            String line = raw.trim();
            if (line.isEmpty())
            {
                continue;
            }
            if (SHOT_MARKER.matcher(line).matches())
            {
                shots.add(line);
            }
            else if (!shots.isEmpty())
            {
                shots.set(shots.size() - 1, shots.get(shots.size() - 1) + "｜" + line);
            }
        }
        if (shots.isEmpty())
        {
            for (String raw : plain.split("\\r?\\n"))
            {
                String line = raw.trim();
                if (!line.isEmpty())
                {
                    shots.add(line);
                }
            }
        }
        return shots;
    }

    /** 存量视频归属回填：有关联分镜但未记镜头的，归入第 1 镜并落库，后续不再重复处理。 */
    private void backfillShotAssignments(List<Map<String, Object>> rows)
    {
        if (rows == null || rows.isEmpty())
        {
            return;
        }
        Map<Long, String> firstShotByStoryboard = new HashMap<>();
        for (Map<String, Object> row : rows)
        {
            Object storyboardIdObj = row.get("sourceStoryboardId");
            if (!(storyboardIdObj instanceof Number) || row.get("shotNo") != null)
            {
                continue;
            }
            Long storyboardId = ((Number) storyboardIdObj).longValue();
            String firstShot = firstShotByStoryboard.get(storyboardId);
            if (firstShot == null)
            {
                if (firstShotByStoryboard.containsKey(storyboardId))
                {
                    continue;
                }
                SysWorkStoryboard storyboard = storyboardMapper.selectById(storyboardId);
                List<String> shots = storyboard == null ? List.of() : parseShots(storyboard.getContent());
                firstShot = shots.isEmpty() ? "" : shots.get(0);
                firstShotByStoryboard.put(storyboardId, firstShot);
            }
            if (firstShot.isEmpty())
            {
                continue;
            }
            row.put("shotNo", 1);
            row.put("shotText", firstShot);
            Object videoIdObj = row.get("videoId");
            if (videoIdObj instanceof Number)
            {
                try
                {
                    videoMapper.updateShotAssignment(((Number) videoIdObj).longValue(), 1, firstShot);
                }
                catch (Exception ignored)
                {
                    // 回填失败不阻断列表返回，下次读取会重试
                }
            }
        }
    }

    /**
     * 生成提示词：用户自定义内容优先，其次是选用人物与分镜原文。
     * 分镜原文始终附在最后，保证视频与这一镜的画面一致。
     */
    private String buildPrompt(SysWorkStoryboard storyboard, String customPrompt, String castLine, String itemsLine, String shotText)
    {
        String content = shotText != null && !shotText.isBlank() ? shotText
                : (storyboard.getContent() == null ? "" : storyboard.getContent());
        String text = content.replaceAll("<[^>]+>", " ").replaceAll("\s+", " ").trim();
        if (text.length() > MAX_PROMPT_CHARS)
        {
            text = text.substring(0, MAX_PROMPT_CHARS);
        }
        String chapter = storyboard.getChapterTitle() == null ? "" : storyboard.getChapterTitle();
        String user = customPrompt == null ? "" : customPrompt.trim();
        StringBuilder sb = new StringBuilder();
        sb.append(user.isEmpty() ? "根据以下分镜生成一段连贯的电影感短剧视频，保持人物、场景与色调一致。"
                : truncate(user, MAX_PROMPT_CHARS));
        if (chapter != null && !chapter.isBlank())
        {
            sb.append("章节：").append(chapter).append("。");
        }
        if (castLine != null && !castLine.isBlank())
        {
            sb.append(castLine);
        }
        if (itemsLine != null && !itemsLine.isBlank())
        {
            sb.append(itemsLine);
        }
        sb.append("分镜内容：").append(text);
        return truncate(sb.toString(), MAX_PROMPT_CHARS + 400);
    }

    /** 选取人物资产：按作品校验后拼成「出镜人物：A（主角）、B」一行；无选择返回空串。 */
    private String characterLine(Long workId, List<Long> characterIds)
    {
        if (characterIds == null || characterIds.isEmpty() || workId == null)
        {
            return "";
        }
        List<String> names = new ArrayList<>();
        for (Long characterId : characterIds)
        {
            if (characterId == null)
            {
                continue;
            }
            SysWorkCharacter character = characterMapper.selectActiveById(workId, characterId);
            if (character == null)
            {
                continue;
            }
            String name = character.getName() == null ? "" : character.getName().trim();
            if (name.isEmpty())
            {
                continue;
            }
            names.add(character.getRoleType() == null || character.getRoleType().isBlank()
                    ? name : name + "（" + character.getRoleType() + "）");
        }
        return names.isEmpty() ? "" : "出镜人物：" + String.join("、", names) + "。";
    }


    /** 选取道具资产：物品无独立 ID，按名称清洗去重后拼成「出境道具：A、B」一行；无选择返回空串。 */
    private String itemLine(List<String> itemNames)
    {
        if (itemNames == null || itemNames.isEmpty())
        {
            return "";
        }
        Set<String> names = new LinkedHashSet<>();
        for (String raw : itemNames)
        {
            if (raw == null)
            {
                continue;
            }
            String name = raw.trim();
            if (name.isEmpty())
            {
                continue;
            }
            names.add(name.length() > 50 ? name.substring(0, 50) : name);
            if (names.size() >= 20)
            {
                break;
            }
        }
        return names.isEmpty() ? "" : "出境道具：" + String.join("、", names) + "。";
    }


    private SysWorkVideo requireOwnVideo(Long ownerId, Long videoId)
    {
        SysWorkVideo video = videoMapper.selectVideoById(videoId);
        if (video == null || Integer.valueOf(1).equals(video.getIsDeleted()))
        {
            throw new IllegalArgumentException("视频不存在");
        }
        if (!ownerId.equals(video.getOwnerId()))
        {
            throw new SecurityException("无权访问该视频");
        }
        return video;
    }

    private SysWork requireOwnWork(Long ownerId, Long workId)
    {
        SysWork work = workMapper.selectWorkById(workId);
        if (work == null)
        {
            throw new IllegalArgumentException("作品不存在");
        }
        if (!ownerId.equals(work.getAuthorId()))
        {
            throw new SecurityException("无权访问该作品");
        }
        return work;
    }

    /** 模型配置了出片时长就按模型出片；未配置时沿用按分镜字数估算的时长。 */
    private int resolveDurationSeconds(VisualModel model, String content)
    {
        if (model != null && model.getDurationSeconds() != null && model.getDurationSeconds() > 0)
        {
            return model.getDurationSeconds();
        }
        return estimateSeconds(content);
    }

    private int estimateSeconds(String content)
    {
        if (content == null || content.isEmpty())
        {
            return MIN_VIDEO_SECONDS;
        }
        String text = content.replaceAll("<[^>]+>", "").replaceAll("\\s+", "");
        return Math.max(MIN_VIDEO_SECONDS, (int) Math.round(text.length() / CHARS_PER_SECOND));
    }

    /**
     * 记录版本清单。storyboard 为空时由 origin 标明来源（upload 本地上传 / prompt 提示词创作）。
     */
    private SysWorkVideoVersion writeVersion(SysWorkVideo video, Long creatorId, SysWorkStoryboard storyboard,
            String origin, String note, VisualModel model, String customPrompt, String castLine, String itemsLine)
    {
        Map<String, Object> manifest = new LinkedHashMap<>();
        if (storyboard != null)
        {
            manifest.put("storyboardId", storyboard.getStoryboardId());
            manifest.put("chapterId", storyboard.getChapterId());
            manifest.put("chapterTitle", storyboard.getChapterTitle());
        }
        else
        {
            manifest.put("origin", origin == null ? "upload" : origin);
            if (video.getSourceChapterId() != null)
            {
                manifest.put("chapterId", video.getSourceChapterId());
                SysWorkChapter chapter = chapterMapper.selectChapterMeta(video.getSourceChapterId());
                if (chapter != null)
                {
                    manifest.put("chapterTitle", chapter.getChapterTitle());
                }
            }
        }
        if (customPrompt != null && !customPrompt.isBlank())
        {
            manifest.put("customPrompt", customPrompt.trim());
        }
        if (castLine != null && !castLine.isBlank())
        {
            manifest.put("cast", castLine);
        }
        if (video.getShotNo() != null)
        {
            manifest.put("shotNo", video.getShotNo());
        }
        if (video.getShotText() != null && !video.getShotText().isBlank())
        {
            manifest.put("shotText", video.getShotText());
        }
        manifest.put("durationSeconds", video.getDurationSeconds());
        if (customPrompt != null && !customPrompt.isBlank())
        {
            manifest.put("customPrompt", customPrompt.trim());
        }
        if (castLine != null && !castLine.isBlank())
        {
            manifest.put("cast", castLine);
        }
        if (itemsLine != null && !itemsLine.isBlank())
        {
            manifest.put("props", itemsLine);
        }
        if (model != null)
        {
            manifest.put("modelKey", model.getModelKey());
            manifest.put("modelName", model.getDisplayName());
        }

        SysWorkVideoVersion version = new SysWorkVideoVersion();
        version.setVideoId(video.getVideoId());
        version.setVersionNo(versionMapper.selectMaxVersionNo(video.getVideoId()) + 1);
        version.setNote(note);
        version.setCreatorId(creatorId);
        try
        {
            version.setManifestJson(objectMapper.writeValueAsString(manifest));
        }
        catch (JsonProcessingException e)
        {
            throw new IllegalStateException("生成版本清单失败", e);
        }
        versionMapper.insertVersion(version);
        return version;
    }

    private Map<String, Object> buildDetail(SysWorkVideo video)
    {
        if (video.getShotNo() == null && video.getSourceStoryboardId() != null)
        {
            try
            {
                SysWorkStoryboard storyboard = storyboardMapper.selectById(video.getSourceStoryboardId());
                List<String> shots = storyboard == null ? List.of() : parseShots(storyboard.getContent());
                if (!shots.isEmpty())
                {
                    video.setShotNo(1);
                    video.setShotText(shots.get(0));
                    videoMapper.updateShotAssignment(video.getVideoId(), 1, shots.get(0));
                }
            }
            catch (Exception ignored)
            {
                // 回填失败不阻断详情返回
            }
        }
        Long videoId = video.getVideoId();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("video", videoMapper.selectVideoRowById(videoId));
        data.put("storyboard", storyboardSummary(video.getSourceStoryboardId()));
        data.put("collection", collectionSummary(video.getWorkId()));
        data.put("versions", versionMapper.selectVersionRowsByVideoId(videoId));
        data.put("reviewRecords", mapReviewRecords(videoId));
        data.put("work", workSummary(video.getWorkId()));
        return data;
    }

    private Map<String, Object> storyboardSummary(Long storyboardId)
    {
        if (storyboardId == null)
        {
            return null;
        }
        SysWorkStoryboard storyboard = storyboardMapper.selectById(storyboardId);
        if (storyboard == null)
        {
            return null;
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("storyboardId", storyboard.getStoryboardId());
        row.put("chapterId", storyboard.getChapterId());
        row.put("chapterTitle", storyboard.getChapterTitle());
        row.put("status", storyboard.getStatus());
        row.put("wordCount", storyboard.getWordCount());
        row.put("content", storyboard.getContent());
        return row;
    }

    private Map<String, Object> collectionSummary(Long workId)
    {
        if (workId == null)
        {
            return null;
        }
        SysWork work = workMapper.selectWorkById(workId);
        if (work == null)
        {
            return null;
        }
        Map<String, Object> row = collectionStats(workId);
        row.put("workId", work.getWorkId());
        row.put("title", work.getTitle());
        return row;
    }

    private Map<String, Object> collectionStats(Long workId)
    {
        Map<String, Object> raw = videoMapper.selectCollectionSummary(workId);
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("videoCount", toInt(raw == null ? null : raw.get("videoCount")));
        stats.put("readyCount", toInt(raw == null ? null : raw.get("readyCount")));
        stats.put("reviewingCount", toInt(raw == null ? null : raw.get("reviewingCount")));
        stats.put("publishedCount", toInt(raw == null ? null : raw.get("publishedCount")));
        stats.put("totalDurationSeconds", toLong(raw == null ? null : raw.get("totalDurationSeconds")));
        return stats;
    }

    private List<Map<String, Object>> mapReviewRecords(Long videoId)
    {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (SysWorkReviewRecord record : reviewRecordMapper.selectByTarget("video", videoId))
        {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("reviewId", record.getReviewId());
            row.put("reviewNo", record.getReviewNo());
            row.put("status", record.getStatus());
            row.put("reviewResult", record.getReviewResult());
            row.put("reviewOpinion", record.getReviewOpinion());
            if (record.getCreatedAt() != null)
            {
                row.put("createdAt",
                        new SimpleDateFormat("yyyy-MM-dd HH:mm").format(record.getCreatedAt()));
            }
            rows.add(row);
        }
        return rows;
    }

    private Map<String, Object> workSummary(Long workId)
    {
        if (workId == null)
        {
            return null;
        }
        SysWork work = workMapper.selectWorkById(workId);
        if (work == null)
        {
            return null;
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("workId", work.getWorkId());
        summary.put("title", work.getTitle());
        summary.put("cover", work.getCover());
        summary.put("summary", work.getSummary());
        summary.put("status", work.getStatus());
        return summary;
    }

    private String nextVideoNo()
    {
        String prefix = "VD" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        return prefix + String.format("%04d", videoMapper.countByNoPrefix(prefix) + 1);
    }

    private static String truncate(String value, int max)
    {
        if (value == null)
        {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static int toInt(Object value)
    {
        return value == null ? 0 : ((Number) value).intValue();
    }

    private static long toLong(Object value)
    {
        return value == null ? 0L : ((Number) value).longValue();
    }
}
