package com.smartscript.platform.content.service.handler;

import java.util.Set;

import org.springframework.stereotype.Component;

import com.smartscript.platform.content.domain.SysWorkVideo;
import com.smartscript.platform.content.mapper.SysWorkVideoMapper;
import com.smartscript.platform.review.domain.ReviewRecord;
import com.smartscript.platform.review.service.ReviewTargetHandler;

/**
 * 视频审核回写：PC 审核工作台对视频做出通过/驳回/发回后，把结果同步到 sys_work_video。
 *
 * @author smartscript
 */
@Component
public class VideoReviewTargetHandler implements ReviewTargetHandler
{
    private static final Set<String> APPLICABLE = Set.of("approved", "revision", "rejected");

    private final SysWorkVideoMapper videoMapper;

    public VideoReviewTargetHandler(SysWorkVideoMapper videoMapper)
    {
        this.videoMapper = videoMapper;
    }

    @Override
    public String targetType()
    {
        return "video";
    }

    @Override
    public void onReviewStatusChanged(ReviewRecord record, String from, String to, Long reviewId)
    {
        if (record.getTargetId() == null || !APPLICABLE.contains(to))
        {
            return;
        }
        SysWorkVideo video = videoMapper.selectVideoById(record.getTargetId());
        if (video == null || Integer.valueOf(1).equals(video.getIsDeleted()))
        {
            return;
        }

        SysWorkVideo patch = new SysWorkVideo();
        patch.setVideoId(video.getVideoId());
        patch.setStatus(to);
        videoMapper.updateVideo(patch);
    }
}
