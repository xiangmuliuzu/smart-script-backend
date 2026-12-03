package com.smartscript.platform.content.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Param;
import com.smartscript.platform.content.domain.SysWorkStoryboard;

/** 作品分镜目录数据层。 */
public interface SysWorkStoryboardMapper
{
    List<SysWorkStoryboard> selectForWork(@Param("workId") Long workId, @Param("owner") boolean owner,
            @Param("includeContent") boolean includeContent, @Param("chapterId") Long chapterId,
            @Param("storyboardId") Long storyboardId);

    /** 公开目录中审核通过的分镜数量。 */
    int countApprovedByWorkId(Long workId);

    SysWorkStoryboard selectById(Long storyboardId);

    List<SysWorkStoryboard> selectAdminList(SysWorkStoryboard query);

    SysWorkStoryboard selectAdminById(Long storyboardId);

    int upsert(SysWorkStoryboard storyboard);

    int review(SysWorkStoryboard storyboard);

    int updateAiReview(SysWorkStoryboard storyboard);

    int softDelete(@Param("storyboardId") Long storyboardId,
            @Param("updateBy") String updateBy);
}
