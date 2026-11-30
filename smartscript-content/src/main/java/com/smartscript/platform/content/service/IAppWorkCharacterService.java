package com.smartscript.platform.content.service;

import java.util.List;
import com.smartscript.platform.content.domain.SysAvatarPreset;
import com.smartscript.platform.content.dto.AppWorkCharacterDto;

/**
 * 作品角色与头像绑定 服务接口
 *
 * 数据来源：sys_work_character（权威绑定）+ sys_work_ledger.characters（首次导入来源）。
 * 规则：台账只新增不删除；改名/删除的旧记录置停用、保留头像。
 *
 * @author smartscript
 */
public interface IAppWorkCharacterService
{
    /**
     * 作者侧角色列表；角色表为空时先从台账惰性导入。
     *
     * @param workId 作品ID
     * @return 全部启用角色（含未设置头像）
     */
    List<AppWorkCharacterDto> listForAuthor(Long workId);

    /**
     * 读者侧角色列表：只返回已设置头像的启用角色。
     *
     * @param workId 作品ID
     * @return 已设置头像的角色
     */
    List<AppWorkCharacterDto> listForReader(Long workId);

    /**
     * 手动新增角色（台账未收录的人物）。
     *
     * @return 新增后的角色；同名为空/重复时抛 IllegalArgumentException
     */
    AppWorkCharacterDto add(Long workId, String name, String alias, String roleType, String intro);

    /**
     * 修改姓名 / 别名 / 类型 / 简介。
     *
     * @return 更新后的角色；不存在返回 null；同名为空/重复时抛 IllegalArgumentException
     */
    AppWorkCharacterDto update(Long workId, Long characterId, String name, String alias, String roleType, String intro);

    /**
     * 绑定预置头像。
     *
     * @return 更新后的角色；角色或预置项不存在返回 null
     */
    AppWorkCharacterDto bindPreset(Long workId, Long characterId, Long presetId);

    /**
     * 绑定上传头像。
     *
     * @return 更新后的角色；角色不存在返回 null；URL 非法抛 IllegalArgumentException
     */
    AppWorkCharacterDto bindUpload(Long workId, Long characterId, String url);

    /**
     * 移除头像。
     *
     * @return 更新后的角色；角色不存在返回 null
     */
    AppWorkCharacterDto clearAvatar(Long workId, Long characterId);

    /** 预置头像库启用项。 */
    List<SysAvatarPreset> listPresets();
}
