package com.smartscript.platform.content.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.smartscript.platform.content.domain.AiSkill;
import com.smartscript.platform.content.domain.AiSkillUser;
import com.smartscript.platform.content.domain.AiSkillUserFile;
import com.smartscript.platform.content.mapper.AiSkillMapper;
import com.smartscript.platform.content.mapper.AiSkillUserMapper;
import com.smartscript.platform.content.service.impl.AiSkillServiceImpl;

/**
 * skill 用户级定制单元测试（E 模块）。
 *
 * 覆盖：按用户合并覆盖、未定制用户不受影响、目录清单标记、原版更新提示、
 * 非法路径/超限拒绝、单文件还原与整包还原。
 */
class AiSkillUserOverrideTest
{
    private AiSkillMapper skillMapper;
    private AiSkillUserMapper userMapper;
    private AiSkillServiceImpl service;

    @BeforeEach
    void setUp() throws Exception
    {
        skillMapper = mock(AiSkillMapper.class);
        userMapper = mock(AiSkillUserMapper.class);
        service = new AiSkillServiceImpl();
        setField(service, "aiSkillMapper", skillMapper);
        setField(service, "aiSkillUserMapper", userMapper);
    }

    private AiSkill bundleSkill()
    {
        List<AiSkillBundleSupport.Entry> entries = new ArrayList<>();
        entries.add(new AiSkillBundleSupport.Entry("demo/SKILL.md", "入口：先定钩子。"));
        entries.add(new AiSkillBundleSupport.Entry("demo/references/01.md", "细则：三秒反转。"));
        AiSkill skill = new AiSkill();
        skill.setId(9L);
        skill.setSkillName("节奏分镜");
        skill.setSkillType("storyboard");
        skill.setStatus("0");
        skill.setFileTree(AiSkillBundleSupport.format(entries));
        skill.setFileContent("入口：先定钩子。");
        skill.setFileCount(2);
        return skill;
    }

    private AiSkillUserFile override(String path, String content)
    {
        AiSkillUserFile file = new AiSkillUserFile();
        file.setUserId(106L);
        file.setSkillId(9L);
        file.setFilePath(path);
        file.setContent(content);
        return file;
    }

    @Test
    @DisplayName("合并：只替换本人改过的文件，其它文件仍用公司基线")
    void resolve_mergesUserOverride()
    {
        when(skillMapper.selectSkillById(9L)).thenReturn(bundleSkill());
        when(userMapper.selectUserFiles(106L, 9L))
                .thenReturn(List.of(override("demo/references/01.md", "我的细则：五秒一反转。")));

        String prompt = service.resolveSkillContent(9L, 106L);
        assertTrue(prompt.contains("我的细则：五秒一反转。"));
        assertTrue(prompt.contains("入口：先定钩子。"));
        assertFalse(prompt.contains("细则：三秒反转。"));
    }

    @Test
    @DisplayName("隔离：未定制的用户仍然拿到公司基线")
    void resolve_otherUserGetsBase()
    {
        when(skillMapper.selectSkillById(9L)).thenReturn(bundleSkill());
        when(userMapper.selectUserFiles(107L, 9L)).thenReturn(List.of());

        String prompt = service.resolveSkillContent(9L, 107L);
        assertTrue(prompt.contains("细则：三秒反转。"));
    }

    @Test
    @DisplayName("单文件 skill：覆盖路径就是 file_name，也能生效")
    void resolve_singleFileOverride()
    {
        AiSkill skill = new AiSkill();
        skill.setId(8L);
        skill.setSkillName("分镜导演");
        skill.setStatus("0");
        skill.setFileName("分镜导演.skill.md");
        skill.setFileContent("公司原版要求");
        when(skillMapper.selectSkillById(8L)).thenReturn(skill);
        when(userMapper.selectUserFiles(106L, 8L))
                .thenReturn(List.of(override("分镜导演.skill.md", "我的版本要求")));

        assertEquals("我的版本要求", service.resolveSkillContent(8L, 106L));
        assertEquals("公司原版要求", service.resolveSkillContent(8L, 108L));
    }

    @Test
    @DisplayName("清单：标出已改文件，并提示公司原版已更新")
    void listFiles_marksEditedAndBaseChanged()
    {
        when(skillMapper.selectSkillById(9L)).thenReturn(bundleSkill());
        when(userMapper.selectUserFiles(106L, 9L))
                .thenReturn(List.of(override("demo/references/01.md", "我的细则")));
        AiSkillUser meta = new AiSkillUser();
        meta.setUserId(106L);
        meta.setSkillId(9L);
        meta.setBaseHash("old-hash");
        when(userMapper.selectUserMeta(106L, 9L)).thenReturn(meta);

        Map<String, Object> result = service.listSkillFiles(9L, 106L);
        assertTrue((Boolean) result.get("customized"));
        assertTrue((Boolean) result.get("baseChanged"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> files = (List<Map<String, Object>>) result.get("files");
        assertEquals(2, files.size());
        assertEquals(true, files.get(1).get("edited"));
        assertEquals(false, files.get(0).get("edited"));
    }

    @Test
    @DisplayName("保存：只允许改基线已有文件，新增路径直接拒绝")
    void save_rejectsUnknownPath()
    {
        when(skillMapper.selectSkillById(9L)).thenReturn(bundleSkill());
        assertThrows(IllegalArgumentException.class,
                () -> service.saveSkillFile(9L, 106L, "demo/new.md", "x"));
        verify(userMapper, never()).upsertUserFile(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("保存：单文件超过 300KB 拒绝")
    void save_rejectsOversize()
    {
        when(skillMapper.selectSkillById(9L)).thenReturn(bundleSkill());
        String big = "字".repeat(120 * 1024);
        assertThrows(IllegalArgumentException.class,
                () -> service.saveSkillFile(9L, 106L, "demo/SKILL.md", big));
    }

    @Test
    @DisplayName("保存：写覆盖前先落定制元信息，并回带已改文件数")
    void save_ok()
    {
        when(skillMapper.selectSkillById(9L)).thenReturn(bundleSkill());
        when(userMapper.countUserFiles(106L, 9L)).thenReturn(1);
        Map<String, Object> result = service.saveSkillFile(9L, 106L, "demo/SKILL.md", "我的入口");
        assertEquals(1, result.get("customizedFiles"));
        verify(userMapper).upsertUserMeta(eq(106L), eq(9L), anyString());
        verify(userMapper).upsertUserFile(106L, 9L, "demo/SKILL.md", "我的入口");
    }

    @Test
    @DisplayName("还原单文件：删掉覆盖，最后一并清掉定制元信息")
    void revertFile_clearsMetaWhenEmpty()
    {
        when(skillMapper.selectSkillById(9L)).thenReturn(bundleSkill());
        when(userMapper.countUserFiles(106L, 9L)).thenReturn(0);
        Map<String, Object> result = service.revertSkillFile(9L, 106L, "demo/SKILL.md");
        assertEquals(false, result.get("edited"));
        verify(userMapper).deleteUserFile(106L, 9L, "demo/SKILL.md");
        verify(userMapper).deleteUserMeta(106L, 9L);
    }

    @Test
    @DisplayName("整包还原：删除全部覆盖与元信息")
    void revertAll_ok()
    {
        when(skillMapper.selectSkillById(9L)).thenReturn(bundleSkill());
        service.revertSkill(9L, 106L);
        verify(userMapper).deleteUserFiles(106L, 9L);
        verify(userMapper).deleteUserMeta(106L, 9L);
    }

    private static void setField(Object target, String name, Object value) throws Exception
    {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}