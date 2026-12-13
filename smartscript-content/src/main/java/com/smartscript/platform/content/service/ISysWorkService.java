package com.smartscript.platform.content.service;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.domain.SysWorkChapter;
import com.smartscript.platform.content.dto.CopyrightAssetDto;
import com.smartscript.platform.content.dto.CopyrightAssetQuery;

/**
 * 作品（只读） 服务层
 *
 * 依据：云端 script_platform_dev 库 sys_work + sys_work_chapter 表 + PC 功能清单
 * （作品管理页：列表、详情、章节查看；清单未列作品新增/编辑/删除，作品录入走
 * 创作端，故本服务只读，写操作归书城作品服务 SysBookstoreService）。
 *
 * @author xiangsipeng
 */
public interface ISysWorkService
{
    /**
     * 查询作品列表（含 authorName/tags）
     *
     * @param query 查询条件（title 模糊、authorId/tagId/status/workType/tradeType 精确，按需传入）
     * @return 作品集合
     */
    public List<SysWork> selectWorkList(SysWork query);

    /**
     * 通过作品ID查询详情（含 authorName/tags）
     *
     * @param workId 作品ID
     * @return 作品对象
     */
    public SysWork selectWorkById(Long workId);

    /**
     * 批量按作品ID查询轻量摘要（workId / title / summary / cover），供版权申请列表批量回填。
     */
    public default Map<Long, SysWork> selectWorkSummariesByIds(Collection<Long> workIds)
    {
        if (workIds == null || workIds.isEmpty())
        {
            return Collections.emptyMap();
        }
        Map<Long, SysWork> map = new java.util.HashMap<>();
        for (Long id : workIds)
        {
            if (id != null && !map.containsKey(id))
            {
                SysWork work = selectWorkById(id);
                if (work != null)
                {
                    map.put(id, work);
                }
            }
        }
        return map;
    }

    /**
     * 按作品ID查询章节列表（分页，不含 content 全文）
     *
     * @param query 查询条件（workId 必传）
     * @return 章节集合
     */
    public List<SysWorkChapter> selectChapterListByWorkId(SysWorkChapter query);

    /**
     * 查询版权资产列表
     *
     * @param query 查询条件
     * @return 版权资产列表
     */
    public List<CopyrightAssetDto> selectCopyrightAssetList(CopyrightAssetQuery query);

    /**
     * 查询版权资产详情（Admin 全平台）
     *
     * @param workId 作品ID
     * @return 版权资产详情
     */
    public CopyrightAssetDto selectCopyrightAssetById(Long workId);

    /**
     * 查询版权资产详情（可限制作者 / 已发布）
     *
     * @param workId 作品ID
     * @param authorId 作者 ID，null 表示不限制
     * @param onlyPublished 是否仅已发布，null/false 表示不限制
     * @return 版权资产详情
     */
    public CopyrightAssetDto selectCopyrightAssetById(Long workId, Long authorId, Boolean onlyPublished);

    /**
     * 更新版权资产状态（Admin 全平台）
     *
     * @param workId 作品ID
     * @param status 状态
     * @param updateBy 更新者
     * @return 影响行数
     */
    public int updateCopyrightAssetStatus(Long workId, String status, String updateBy);

    /**
     * 更新版权资产状态（可限制作者，创作者侧上下架）
     *
     * @param workId 作品ID
     * @param status 状态
     * @param updateBy 更新者
     * @param authorId 作者 ID，null 表示不限制
     * @return 影响行数
     */
    public int updateCopyrightAssetStatus(Long workId, String status, String updateBy, Long authorId);
}
