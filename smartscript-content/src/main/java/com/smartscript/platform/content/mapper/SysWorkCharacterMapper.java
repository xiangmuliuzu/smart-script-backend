package com.smartscript.platform.content.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Param;
import com.smartscript.platform.content.domain.SysWorkCharacter;

/**
 * 作品角色与头像绑定 数据层
 *
 * 依据：sql/smartscript_full_init.sql 第 19 部分的 sys_work_character。
 * 唯一键 (work_id, name)；台账同步使用 INSERT IGNORE，保证幂等且不覆盖已有头像。
 *
 * @author smartscript
 */
public interface SysWorkCharacterMapper
{
    /** 作者侧：作品下全部启用角色，按排序号与创建顺序。 */
    List<SysWorkCharacter> selectActiveByWorkId(Long workId);

    /** 读者侧：只取已设置头像的启用角色。 */
    List<SysWorkCharacter> selectReaderByWorkId(Long workId);

    /** 按作品 + 角色ID查询启用角色，不存在返回 null。 */
    SysWorkCharacter selectActiveById(@Param("workId") Long workId, @Param("characterId") Long characterId);

    /** 新增角色，返回自增主键。 */
    int insertCharacter(SysWorkCharacter character);

    /** 台账同步：按 (work_id, name) 去重插入，已存在则忽略，返回影响行数。 */
    int insertIgnore(SysWorkCharacter character);

    /** 修改别名 / 类型 / 简介（姓名以台账为准，不在此改）。 */
    int updateBase(SysWorkCharacter character);

    /** 绑定头像（预置或上传）。 */
    int updateAvatar(@Param("workId") Long workId, @Param("characterId") Long characterId,
            @Param("avatarUrl") String avatarUrl, @Param("avatarSource") String avatarSource);

    /** 移除头像。 */
    int clearAvatar(@Param("workId") Long workId, @Param("characterId") Long characterId);

    /**
     * 同名角色计数（不区分状态）。
     *
     * 唯一键 (work_id, name) 覆盖所有状态，查重必须同样覆盖，
     * 否则同名停用记录会让新增直接撞唯一键变成 500。
     */
    int countName(@Param("workId") Long workId, @Param("name") String name,
            @Param("excludeId") Long excludeId);

    /** 当前最大排序号，用于手动新增。 */
    int selectMaxSortNo(Long workId);
}
