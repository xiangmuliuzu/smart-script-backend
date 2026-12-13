package com.smartscript.platform.content.service.impl;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.domain.SysWorkChapter;
import com.smartscript.platform.content.domain.WorkLicensePrice;
import com.smartscript.platform.content.dto.AppWorkTagDto;
import com.smartscript.platform.content.dto.CopyrightAssetDto;
import com.smartscript.platform.content.dto.CopyrightAssetQuery;
import com.smartscript.platform.content.mapper.SysTagMapper;
import com.smartscript.platform.content.mapper.SysWorkChapterMapper;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.content.mapper.WorkLicensePriceMapper;
import com.smartscript.platform.content.service.ISysWorkService;
import com.smartscript.platform.content.util.WorkShelfPricingGuard;
import com.smartscript.platform.content.util.WorkStatusDeriver;

/**
 * 作品（只读） 服务层处理
 *
 * 依据：云端 script_platform_dev 库 sys_work + sys_work_chapter 表。
 * 反推处理点：作品管理页只读，写操作走书城作品服务 SysBookstoreService；
 * 章节列表查询委托 SysWorkChapterMapper。
 *
 * @author xiangsipeng
 */
@Service
public class SysWorkServiceImpl implements ISysWorkService
{
    @Autowired
    private SysContentWorkMapper workMapper;

    @Autowired
    private SysWorkChapterMapper chapterMapper;

    @Autowired
    private SysTagMapper tagMapper;

    @Autowired(required = false)
    private WorkLicensePriceMapper licensePriceMapper;

    @Override
    public List<SysWork> selectWorkList(SysWork query)
    {
        List<SysWork> works = workMapper.selectWorkList(query);
        fillTags(works);
        return works;
    }

    @Override
    public SysWork selectWorkById(Long workId)
    {
        SysWork work = workMapper.selectWorkById(workId);
        if (work != null)
        {
            fillTags(List.of(work));
            fillLicensePrices(work);
        }
        return work;
    }

    @Override
    public Map<Long, SysWork> selectWorkSummariesByIds(Collection<Long> workIds)
    {
        if (workIds == null || workIds.isEmpty())
        {
            return Collections.emptyMap();
        }
        List<Long> cleanIds = workIds.stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
        if (cleanIds.isEmpty())
        {
            return Collections.emptyMap();
        }
        List<SysWork> rows = workMapper.selectWorkSummariesByIds(cleanIds);
        if (rows == null || rows.isEmpty())
        {
            return Collections.emptyMap();
        }
        Map<Long, SysWork> map = new HashMap<>(rows.size() * 2);
        for (SysWork row : rows)
        {
            if (row != null && row.getWorkId() != null)
            {
                map.put(row.getWorkId(), row);
            }
        }
        return map;
    }

    /** 管理端详情展示作者的授权定价档位：优先读档位表，旧数据回落三列。 */
    private void fillLicensePrices(SysWork work)
    {
        if (work.getWorkId() == null)
        {
            return;
        }
        List<WorkLicensePrice> tiers = licensePriceMapper == null
                ? List.of()
                : licensePriceMapper.selectByWorkId(work.getWorkId());
        work.setLicensePrices(tiers != null && !tiers.isEmpty()
                ? tiers
                : WorkLicensePrice.builtinTiers(work.getPriceNonExclusive(), work.getPriceExclusive(),
                        work.getPriceAdaptation()));
    }

    /** 批量回填作品标签，避免列表逐作品查询造成 N+1 */
    private void fillTags(List<SysWork> works)
    {
        if (works == null || works.isEmpty())
        {
            return;
        }
        List<Long> workIds = works.stream()
                .map(SysWork::getWorkId)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        if (workIds.isEmpty())
        {
            return;
        }
        Map<Long, List<AppWorkTagDto>> grouped = tagMapper.selectWorkTagRows(workIds).stream()
                .collect(Collectors.groupingBy(AppWorkTagDto::getWorkId));
        for (SysWork work : works)
        {
            work.setTags(grouped.getOrDefault(work.getWorkId(), List.of()));
        }
    }

    @Override
    public List<SysWorkChapter> selectChapterListByWorkId(SysWorkChapter query)
    {
        return chapterMapper.selectChapterListByWorkId(query);
    }

    @Override
    public List<CopyrightAssetDto> selectCopyrightAssetList(CopyrightAssetQuery query)
    {
        return workMapper.selectCopyrightAssetList(query);
    }

    @Override
    public CopyrightAssetDto selectCopyrightAssetById(Long workId)
    {
        return selectCopyrightAssetById(workId, null, null);
    }

    @Override
    public CopyrightAssetDto selectCopyrightAssetById(Long workId, Long authorId, Boolean onlyPublished)
    {
        return workMapper.selectCopyrightAssetById(workId, authorId, onlyPublished);
    }

    @Override
    public int updateCopyrightAssetStatus(Long workId, String status, String updateBy)
    {
        return updateCopyrightAssetStatus(workId, status, updateBy, null);
    }

    @Override
    public int updateCopyrightAssetStatus(Long workId, String status, String updateBy, Long authorId)
    {
        // 上架前置：与作者自助上架同一套定价校验，避免管理端/PC 绕过限制
        if (WorkStatusDeriver.ON_SHELF.equals(status))
        {
            SysWork work = workMapper.selectWorkById(workId);
            if (work == null)
            {
                throw new IllegalArgumentException("作品不存在，不能上架");
            }
            fillLicensePrices(work);
            WorkShelfPricingGuard.requirePublishable(work, work.getLicensePrices());
        }
        return workMapper.updateCopyrightAssetStatus(workId, status, updateBy, authorId);
    }
}


