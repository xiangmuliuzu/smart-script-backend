package com.smartscript.platform.content.mapper;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;
import com.smartscript.platform.content.domain.SysWorkVideoVersion;

/**
 * 成片版本记录 数据层
 *
 * 版本只记集列表快照，不复制视频文件。
 *
 * @author smartscript
 */
public interface SysWorkVideoVersionMapper
{
    /** 视频下全部版本（驼峰别名 Map，创建时间已格式化），按版本号倒序。 */
    List<Map<String, Object>> selectVersionRowsByVideoId(@Param("videoId") Long videoId);

    /** 当前最大版本号，无记录返回 0。 */
    int selectMaxVersionNo(@Param("videoId") Long videoId);

    /** 写一条版本快照。 */
    int insertVersion(SysWorkVideoVersion version);
}
