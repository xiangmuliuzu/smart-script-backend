package com.smartscript.platform.content.service.impl;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import com.smartscript.platform.content.domain.SysAvatarPreset;
import com.smartscript.platform.content.domain.SysWorkCharacter;
import com.smartscript.platform.content.domain.SysWorkLedger;
import com.smartscript.platform.content.dto.AppWorkCharacterDto;
import com.smartscript.platform.content.mapper.SysAvatarPresetMapper;
import com.smartscript.platform.content.mapper.SysWorkCharacterMapper;
import com.smartscript.platform.content.mapper.SysWorkLedgerMapper;
import com.smartscript.platform.content.service.IAppWorkCharacterService;

/**
 * 作品角色与头像绑定 服务实现
 *
 * 依据：sys_work_character / sys_avatar_preset / sys_work_ledger。
 * 台账导入规则与 App 端 outline_sections.dart 的「姓名：」解析保持一致：
 *   - 一行一个人物，行首「姓名：」或「姓名（状态变化）：」；
 *   - 跳过「第 N 集」等以“第”开头的行，以及 姓名/身份/性格/关系/备注 这类字段名；
 *   - 同名只导入一次，绝不覆盖已有头像。
 *
 * @author smartscript
 */
@Service
public class AppWorkCharacterServiceImpl implements IAppWorkCharacterService
{
    /** 姓名长度上限，与列 varchar(50) 一致 */
    private static final int NAME_MAX = 50;

    /** 别名长度上限 */
    private static final int ALIAS_MAX = 100;

    /** 角色类型长度上限 */
    private static final int ROLE_TYPE_MAX = 20;

    /** 人物简介长度上限，与列 varchar(500) 一致 */
    private static final int INTRO_MAX = 500;

    /** 头像 URL 长度上限 */
    private static final int AVATAR_URL_MAX = 500;

    /** 单次从台账导入的人物上限，避免异常长文本把列表撑爆 */
    private static final int IMPORT_LIMIT = 60;

    /** 台账行内不作为人物姓名的字段名 / 段落标题 */
    private static final Set<String> RESERVED_KEYS = Set.of(
            "姓名", "身份", "性格", "关系", "备注",
            // 台账的段落标题：AI 续写会写「分集事件卡：」这类块名，
            // 若按「姓名：」解析会误导入成人物（实测作品 165 出现过）。
            "分集事件卡", "分集事件", "人物卡", "事件卡", "人物列表", "角色列表",
            "主要人物", "人物设定", "人物关系", "时间线", "伏笔", "物品", "线索",
            "大纲", "设定", "世界观", "分集");

    /** 台账「姓名（备注）：正文」行 */
    private static final Pattern LEDGER_LINE =
            Pattern.compile("^([^：:]{1,20}?)(?:[（(]([^）)]{0,50})[）)])?[：:](.*)$");

    @Autowired
    private SysWorkCharacterMapper characterMapper;

    @Autowired
    private SysAvatarPresetMapper presetMapper;

    @Autowired
    private SysWorkLedgerMapper ledgerMapper;

    @Override
    public List<AppWorkCharacterDto> listForAuthor(Long workId)
    {
        List<SysWorkCharacter> rows = characterMapper.selectActiveByWorkId(workId);
        // 台账会随 AI 续写不断追加人物，故每次进入列表都做一次增量导入：
        // 只补台账里新增的姓名，已存在（含已绑头像）的记录一律不动。
        if (syncFromLedger(workId, rows))
        {
            rows = characterMapper.selectActiveByWorkId(workId);
        }
        return toDtoList(rows);
    }

    @Override
    public List<AppWorkCharacterDto> listForReader(Long workId)
    {
        return toDtoList(characterMapper.selectReaderByWorkId(workId));
    }

    @Override
    public AppWorkCharacterDto add(Long workId, String name, String alias, String roleType, String intro)
    {
        String cleanName = requireName(name);
        // 查重覆盖所有状态：唯一键 (work_id, name) 不区分 status，
        // 只查启用记录会让同名停用记录在插入时撞唯一键变成 500。
        if (characterMapper.countName(workId, cleanName, null) > 0)
        {
            throw new IllegalArgumentException("该人物已在列表中");
        }
        SysWorkCharacter character = new SysWorkCharacter();
        character.setWorkId(workId);
        character.setName(cleanName);
        character.setAlias(normalizeOptional(alias, ALIAS_MAX, "别名"));
        character.setRoleType(normalizeOptional(roleType, ROLE_TYPE_MAX, "角色类型"));
        character.setIntro(normalizeOptional(intro, INTRO_MAX, "人物简介"));
        character.setSortNo(characterMapper.selectMaxSortNo(workId) + 1);
        try
        {
            characterMapper.insertCharacter(character);
        }
        catch (DuplicateKeyException e)
        {
            // 两个请求同时通过上面的查重时，唯一键 (work_id, name) 兜底：
            // 按业务错误返回 400，不把并发重复新增暴露成 500。
            throw new IllegalArgumentException("该人物已在列表中");
        }
        return toDto(characterMapper.selectActiveById(workId, character.getCharacterId()));
    }

    @Override
    public AppWorkCharacterDto update(Long workId, Long characterId, String name, String alias, String roleType, String intro)
    {
        SysWorkCharacter existing = characterMapper.selectActiveById(workId, characterId);
        if (existing == null)
        {
            return null;
        }
        // 姓名以 AI 台账为准，此处不允许改名：
        // 改名后下次台账同步会把台账里的旧姓名当成新人物重新导入，列表出现重复。
        String cleanName = name == null ? "" : name.trim();
        if (!cleanName.isEmpty() && !cleanName.equals(existing.getName()))
        {
            throw new IllegalArgumentException("人物姓名以 AI 台账为准，请到台账中修改");
        }
        existing.setAlias(normalizeOptional(alias, ALIAS_MAX, "别名"));
        existing.setRoleType(normalizeOptional(roleType, ROLE_TYPE_MAX, "角色类型"));
        // intro 缺省（null）表示本次不改简介，空字符串才清空
        if (intro != null)
        {
            existing.setIntro(normalizeOptional(intro, INTRO_MAX, "人物简介"));
        }
        characterMapper.updateBase(existing);
        return toDto(characterMapper.selectActiveById(workId, characterId));
    }

    @Override
    public AppWorkCharacterDto bindPreset(Long workId, Long characterId, Long presetId)
    {
        SysWorkCharacter existing = characterMapper.selectActiveById(workId, characterId);
        if (existing == null)
        {
            return null;
        }
        SysAvatarPreset preset = presetMapper.selectEnabledById(presetId);
        if (preset == null || preset.getUrl() == null || preset.getUrl().isEmpty())
        {
            return null;
        }
        characterMapper.updateAvatar(workId, characterId, preset.getUrl(), "preset");
        return toDto(characterMapper.selectActiveById(workId, characterId));
    }

    @Override
    public AppWorkCharacterDto bindUpload(Long workId, Long characterId, String url)
    {
        SysWorkCharacter existing = characterMapper.selectActiveById(workId, characterId);
        if (existing == null)
        {
            return null;
        }
        String cleanUrl = url == null ? "" : url.trim();
        boolean allowed = cleanUrl.startsWith("/profile/")
                || cleanUrl.startsWith("http://")
                || cleanUrl.startsWith("https://");
        if (!allowed || cleanUrl.length() > AVATAR_URL_MAX)
        {
            throw new IllegalArgumentException("头像地址不合法，请重新上传");
        }
        characterMapper.updateAvatar(workId, characterId, cleanUrl, "upload");
        return toDto(characterMapper.selectActiveById(workId, characterId));
    }

    @Override
    public AppWorkCharacterDto clearAvatar(Long workId, Long characterId)
    {
        if (characterMapper.selectActiveById(workId, characterId) == null)
        {
            return null;
        }
        characterMapper.clearAvatar(workId, characterId);
        return toDto(characterMapper.selectActiveById(workId, characterId));
    }

    @Override
    public List<SysAvatarPreset> listPresets()
    {
        return presetMapper.selectEnabled();
    }

    /**
     * 从台账「主要人物」增量导入姓名，返回是否插入了新人物。
     *
     * 只补台账中尚未出现在列表里的姓名；既有记录（含已绑定的头像、作者编辑过的简介）
     * 一律不覆盖。排序接在现有最大 sort_no 之后，避免续写新增的人物排到主角前面。
     *
     * 姓名唯一由台账决定：[update] 已禁止改名，故不会出现「改名后旧姓名被重新导入」的重复。
     */
    private boolean syncFromLedger(Long workId, List<SysWorkCharacter> existing)
    {
        SysWorkLedger ledger = ledgerMapper.selectByWorkId(workId);
        if (ledger == null || ledger.getCharacters() == null || ledger.getCharacters().trim().isEmpty())
        {
            return false;
        }
        Set<String> existingNames = new HashSet<>();
        int nextSortNo = 1;
        for (SysWorkCharacter row : existing)
        {
            if (row.getName() != null)
            {
                existingNames.add(row.getName());
            }
            int sortNo = row.getSortNo() == null ? 0 : row.getSortNo();
            if (sortNo >= nextSortNo)
            {
                nextSortNo = sortNo + 1;
            }
        }
        int added = 0;
        for (String raw : ledger.getCharacters().split("\\r?\\n"))
        {
            if (added >= IMPORT_LIMIT)
            {
                break;
            }
            String line = raw == null ? "" : raw.trim();
            if (line.isEmpty())
            {
                continue;
            }
            line = line.replaceFirst("^[-*•·]\\s*", "");
            Matcher matcher = LEDGER_LINE.matcher(line);
            if (!matcher.matches())
            {
                continue;
            }
            String name = matcher.group(1) == null ? "" : matcher.group(1).trim();
            if (name.isEmpty() || name.startsWith("第") || RESERVED_KEYS.contains(name)
                    || name.length() > NAME_MAX || !existingNames.add(name))
            {
                continue;
            }
            SysWorkCharacter character = new SysWorkCharacter();
            character.setWorkId(workId);
            character.setName(name);
            character.setIntro(truncate(matcher.group(3), INTRO_MAX));
            character.setSortNo(nextSortNo);
            // 只有真正插入才算新增：同名停用记录会让 insertIgnore 忽略本次插入，
            // 若仍按行计数，每次进入列表都会白白重新查询一遍。
            if (characterMapper.insertIgnore(character) > 0)
            {
                nextSortNo++;
                added++;
            }
        }
        return added > 0;
    }

    private static String requireName(String name)
    {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty())
        {
            throw new IllegalArgumentException("请填写人物姓名");
        }
        if (clean.length() > NAME_MAX)
        {
            throw new IllegalArgumentException("人物姓名不能超过 " + NAME_MAX + " 个字符");
        }
        return clean;
    }

    /**
     * 台账简介清洗：去空白、去行首标点；超长按字符截断而不是报错。
     *
     * 台账文本由 AI 生成，长度不可控，导入阶段只做兜底截断，不因超长中断整批导入。
     */
    private static String truncate(String value, int max)
    {
        if (value == null)
        {
            return null;
        }
        String clean = value.trim().replaceFirst("^[：:，,、\\s]+", "");
        if (clean.isEmpty())
        {
            return null;
        }
        return clean.length() > max ? clean.substring(0, max) : clean;
    }

    private static String normalizeOptional(String value, int max, String label)
    {
        if (value == null)
        {
            return null;
        }
        String clean = value.trim();
        if (clean.isEmpty())
        {
            return null;
        }
        if (clean.length() > max)
        {
            throw new IllegalArgumentException(label + "不能超过 " + max + " 个字符");
        }
        return clean;
    }

    private static List<AppWorkCharacterDto> toDtoList(List<SysWorkCharacter> rows)
    {
        List<AppWorkCharacterDto> result = new ArrayList<>();
        if (rows == null)
        {
            return result;
        }
        for (SysWorkCharacter row : rows)
        {
            result.add(toDto(row));
        }
        return result;
    }

    private static AppWorkCharacterDto toDto(SysWorkCharacter row)
    {
        if (row == null)
        {
            return null;
        }
        AppWorkCharacterDto dto = new AppWorkCharacterDto();
        dto.setCharacterId(row.getCharacterId());
        dto.setName(row.getName());
        dto.setAlias(row.getAlias());
        dto.setRoleType(row.getRoleType());
        dto.setIntro(row.getIntro());
        dto.setAvatarUrl(row.getAvatarUrl());
        dto.setAvatarSource(row.getAvatarSource());
        return dto;
    }
}
