package com.smartscript.platform.review.mapper;

import com.smartscript.platform.review.domain.vo.WorkChapterVO;
import com.smartscript.platform.review.domain.vo.WorkContentVO;
import org.apache.ibatis.annotations.Param;
import java.util.List;
import java.util.Map;

/**
 * 审核内容查询：人工审核时读取作品完整内容（简介 + 章节正文）。
 * 直接查 sys_work / sys_work_chapter，避免 review 模块跨依赖 content 模块。
 */
public interface ReviewWorkContentMapper {

    /** 作品基础内容：标题、类型、简介 */
    WorkContentVO selectWorkContent(@Param("workId") Long workId);

    /** 章节列表（正文为原始存储，service 层转纯文本） */
    List<WorkChapterVO> selectWorkChapters(@Param("workId") Long workId);
    int applyChapterReviewResult(@Param("workId") Long workId, @Param("reviewId") Long reviewId,
                                 @Param("status") String status);

    /** 视频基础信息（含关联剧本标题） */
    Map<String, Object> selectVideoContent(@Param("videoId") Long videoId);

    /** 视频的来源分镜（单条）；历史视频没有来源分镜时返回 null */
    Map<String, Object> selectVideoStoryboard(@Param("videoId") Long videoId);
}
