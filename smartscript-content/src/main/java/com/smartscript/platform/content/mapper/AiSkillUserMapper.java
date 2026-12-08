package com.smartscript.platform.content.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Param;
import com.smartscript.platform.content.domain.AiSkillUser;
import com.smartscript.platform.content.domain.AiSkillUserFile;

/**
 * AI skill 用户级覆盖数据层
 *
 * 依据：云端 script_platform_dev 库 sys_ai_skill_user / sys_ai_skill_user_file。
 *
 * @author xiangsipeng
 */
public interface AiSkillUserMapper
{
    /** 某用户某 skill 的定制元信息（未定制返回 null） */
    AiSkillUser selectUserMeta(@Param("userId") Long userId, @Param("skillId") Long skillId);

    /** 某用户某 skill 的全部文件覆盖 */
    List<AiSkillUserFile> selectUserFiles(@Param("userId") Long userId, @Param("skillId") Long skillId);

    /** 某用户某 skill 的单个文件覆盖（未改返回 null） */
    AiSkillUserFile selectUserFile(@Param("userId") Long userId, @Param("skillId") Long skillId,
                                   @Param("filePath") String filePath);

    /** 写入/更新定制元信息（唯一键 user_id + skill_id） */
    int upsertUserMeta(@Param("userId") Long userId, @Param("skillId") Long skillId,
                       @Param("baseHash") String baseHash);

    /** 写入/更新单文件覆盖（唯一键 user_id + skill_id + file_path） */
    int upsertUserFile(@Param("userId") Long userId, @Param("skillId") Long skillId,
                       @Param("filePath") String filePath, @Param("content") String content);

    /** 删除单文件覆盖 */
    int deleteUserFile(@Param("userId") Long userId, @Param("skillId") Long skillId,
                       @Param("filePath") String filePath);

    /** 删除某用户某 skill 的全部文件覆盖 */
    int deleteUserFiles(@Param("userId") Long userId, @Param("skillId") Long skillId);

    /** 删除定制元信息 */
    int deleteUserMeta(@Param("userId") Long userId, @Param("skillId") Long skillId);

    /** 统计某用户某 skill 已覆盖的文件数 */
    int countUserFiles(@Param("userId") Long userId, @Param("skillId") Long skillId);
}