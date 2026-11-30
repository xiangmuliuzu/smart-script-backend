package com.smartscript.platform.content.mapper;

import java.util.List;
import com.smartscript.platform.content.domain.SysAvatarPreset;

/**
 * 预置动漫头像库 数据层
 *
 * 依据：sql/smartscript_full_init.sql 第 19 部分的 sys_avatar_preset。
 *
 * @author smartscript
 */
public interface SysAvatarPresetMapper
{
    /** 全部启用项，按分类与排序号。 */
    List<SysAvatarPreset> selectEnabled();

    /** 按主键取启用项；不存在或已停用返回 null。 */
    SysAvatarPreset selectEnabledById(Long presetId);
}
