package com.smartscript.platform.content.job;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.smartscript.platform.content.domain.SysWorkVideo;
import com.smartscript.platform.content.exception.AiServiceUnavailableException;
import com.smartscript.platform.content.mapper.SysWorkVideoMapper;
import com.smartscript.platform.content.service.VideoAssetStorage;
import com.smartscript.platform.content.service.VideoGenerationClient;
import com.smartscript.platform.content.service.VideoGenerationClient.TaskResult;

/**
 * 视频生成任务轮询：把百炼异步任务的进度回写到 sys_work_video。
 *
 * 只处理 queued/running 且有任务 ID 的记录；查询失败时保持原状态，
 * 下一轮继续重试，避免网络抖动把任务误判为失败。
 */
@Component
public class VideoGenerationJob
{
    private static final Logger log = LoggerFactory.getLogger(VideoGenerationJob.class);

    private static final int BATCH_SIZE = 20;

    private final SysWorkVideoMapper videoMapper;

    private final VideoGenerationClient generationClient;

    private final VideoAssetStorage videoAssetStorage;

    public VideoGenerationJob(SysWorkVideoMapper videoMapper, VideoGenerationClient generationClient,
            VideoAssetStorage videoAssetStorage)
    {
        this.videoMapper = videoMapper;
        this.generationClient = generationClient;
        this.videoAssetStorage = videoAssetStorage;
    }

    @Scheduled(fixedDelay = 15000, initialDelay = 20000)
    public void pollTasks()
    {
        if (!generationClient.isConfigured())
        {
            return;
        }
        List<SysWorkVideo> pending = videoMapper.selectPendingGenerations(BATCH_SIZE);
        for (SysWorkVideo video : pending)
        {
            pollOne(video);
        }
    }

    private void pollOne(SysWorkVideo video)
    {
        TaskResult result;
        try
        {
            result = generationClient.fetch(video.getGenerationTaskId());
        }
        catch (AiServiceUnavailableException e)
        {
            log.warn("视频生成任务查询失败 videoId={} taskId={}：{}",
                    video.getVideoId(), video.getGenerationTaskId(), e.getMessage());
            return;
        }

        String status = result.getStatus();
        if ("queued".equals(status) || "running".equals(status))
        {
            if (!status.equals(video.getGenerationStatus()))
            {
                SysWorkVideo patch = new SysWorkVideo();
                patch.setVideoId(video.getVideoId());
                patch.setGenerationStatus(status);
                videoMapper.updateVideo(patch);
            }
            return;
        }

        SysWorkVideo patch = new SysWorkVideo();
        patch.setVideoId(video.getVideoId());
        if ("succeeded".equals(status))
        {
            if (result.getVideoUrl() == null || result.getVideoUrl().isBlank())
            {
                patch.setGenerationStatus("failed");
                patch.setGenerationError("视频生成完成但未返回视频地址，请重新生成");
            }
            else
            {
                patch.setGenerationStatus("succeeded");
                patch.setVideoUrl(persistVideo(video.getVideoId(), result.getVideoUrl()));
                patch.setGenerationError("");
            }
        }
        else
        {
            // failed / cancelled / 未知状态都按失败处理，保留原因供作者重试。
            patch.setGenerationStatus("failed");
            String message = result.getError();
            if (message == null || message.isBlank())
            {
                message = "cancelled".equals(status) ? "视频生成任务已取消" : "视频生成失败，请重新生成";
            }
            patch.setGenerationError(message.length() > 500 ? message.substring(0, 500) : message);
        }
        videoMapper.updateVideo(patch);
        log.info("视频生成任务结束 videoId={} status={}", video.getVideoId(), status);
    }

    /** 上游地址是 24 小时临时签名，先转存 MinIO；转存失败仍用上游地址，不把成片判失败。 */
    private String persistVideo(Long videoId, String upstreamUrl)
    {
        try
        {
            return videoAssetStorage.store(videoId, upstreamUrl);
        }
        catch (Exception e)
        {
            log.warn("成片转存失败，暂用上游地址 videoId={}：{}", videoId, e.getClass().getSimpleName());
            return upstreamUrl;
        }
    }
}
