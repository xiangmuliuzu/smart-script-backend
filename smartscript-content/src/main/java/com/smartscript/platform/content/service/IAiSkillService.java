package com.smartscript.platform.content.service;

import java.util.List;
import java.util.Map;
import com.smartscript.platform.content.domain.AiSkill;

/**
 * AI 导演风格 skill 服务
 *
 * @author xiangsipeng
 */
public interface IAiSkillService
{
    /**
     * 查询 skill 列表（管理员端，不含 file_content）
     *
     * @param query 查询条件（skillName 模糊、status 精确）
     * @return skill 集合
     */
    List<AiSkill> selectSkillList(AiSkill query);

    /**
     * 通过 ID 查询 skill（含 file_content）
     *
     * @param id skill ID
     * @return skill（无则 null）
     */
    AiSkill selectSkillById(Long id);

    /**
     * 新增 skill（校验名称唯一）
     *
     * @param skill skill
     * @return 新增后的 skill（含 id）
     */
    AiSkill insertSkill(AiSkill skill);

    /**
     * 修改 skill（校验名称唯一，排除自身；动态更新非空字段）
     *
     * @param skill skill
     * @return 修改后的 skill
     */
    AiSkill updateSkill(AiSkill skill);

    /**
     * 删除 skill（物理删除）
     *
     * @param id skill ID
     */
    void deleteSkillById(Long id);

    /**
     * 查询全部正常 skill 轻量列表（用户端「导演(skill)选择」下拉用）
     *
     * @return skill 集合（不含 file_content）
     */
    List<AiSkill> selectEnabledSkillBrief();

    /**
     * 读取指定 skill 的文本内容（AI 调用注入 prompt 用）。
     *
     * skill 不存在 / 已停用 / 内容为空时返回 null，调用方按「未选择 skill」处理，
     * 不阻断 AI 调用。
     *
     * @param skillId skill ID
     * @return skill 文本内容（无则 null）
     */
    String resolveSkillContent(Long skillId);

    /**
     * 读取指定 skill 的文本内容，并叠加该用户自己的文件覆盖（AI 调用注入 prompt 用）。
     *
     * userId 为 null 时等价于只读公司基线；未定制/已停用/内容为空时返回基线。
     *
     * @param skillId skill ID
     * @param userId  当前登录用户 ID（可为 null）
     * @return skill 文本内容（无则 null）
     */
    String resolveSkillContent(Long skillId, Long userId);

    /**
     * 用户在某一 skill 上的文件清单（目录树数据源）。
     *
     * 返回 skillName / skillType / customized / baseChanged / baseHash /
     * currentBaseHash / files=[{path, baseSize, size, edited, orphan}]。
     *
     * @param skillId skill ID
     * @param userId  当前用户 ID
     * @return 清单
     */
    Map<String, Object> listSkillFiles(Long skillId, Long userId);

    /**
     * 读取单个文件内容（用户覆盖优先），并回带基线内容供「对比/单文件还原」。
     *
     * @param skillId  skill ID
     * @param userId   当前用户 ID
     * @param filePath 基线内的相对路径
     * @return {path, content, baseContent, edited}
     */
    Map<String, Object> readSkillFile(Long skillId, Long userId, String filePath);

    /**
     * 保存用户对单个文件的修改（只影响本人，不改基线）。
     *
     * @param skillId  skill ID
     * @param userId   当前用户 ID
     * @param filePath 基线内的相对路径
     * @param content  新内容
     * @return {path, edited, customizedFiles}
     */
    Map<String, Object> saveSkillFile(Long skillId, Long userId, String filePath, String content);

    /**
     * 还原单个文件为公司当前基线。
     *
     * @param skillId  skill ID
     * @param userId   当前用户 ID
     * @param filePath 相对路径
     * @return {path, edited=false, customizedFiles}
     */
    Map<String, Object> revertSkillFile(Long skillId, Long userId, String filePath);

    /**
     * 整包还原：删除该用户在此 skill 上的全部覆盖。
     *
     * @param skillId skill ID
     * @param userId  当前用户 ID
     * @return {skillId, customized=false, customizedFiles=0}
     */
    Map<String, Object> revertSkill(Long skillId, Long userId);
}
