package com.smartscript.platform.content.service.impl;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.ruoyi.common.exception.ServiceException;
import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.domain.WorkLicensePrice;
import com.smartscript.platform.content.dto.AppWorkTagDto;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.content.mapper.SysTagMapper;
import com.smartscript.platform.content.mapper.WorkLicensePriceMapper;
import com.smartscript.platform.content.service.ISysBookstoreService;
import com.smartscript.platform.content.util.WorkShelfPricingGuard;

/**
 * 书城作品管理 服务层处理
 *
 * 依据：云端 script_platform_dev 库 sys_work 表。
 * 反推处理点：书城与作品管理共享 sys_work 表，复用 SysContentWorkMapper，不单建 Mapper。
 * status/trade_enabled/ext_json 三处写操作均做防御性裁剪，避免调用方误传其他字段
 * 被动态 SQL 一并更新。
 * 业务联动：下架自动关闭交易；开启交易前置校验上架状态——保证「已下架作品不可交易」。
 *
 * @author xiangsipeng
 */
@Service
public class SysBookstoreServiceImpl implements ISysBookstoreService
{
    @Autowired
    private SysContentWorkMapper workMapper;

    @Autowired
    private SysTagMapper tagMapper;

    @Autowired(required = false)
    private WorkLicensePriceMapper licensePriceMapper;

    /** 上架校验用档位：优先读 sys_work_license_price，旧数据回落 sys_work 三列。 */
    private List<WorkLicensePrice> resolveLicensePrices(SysWork work)
    {
        if (licensePriceMapper != null && work.getWorkId() != null)
        {
            List<WorkLicensePrice> rows = licensePriceMapper.selectByWorkId(work.getWorkId());
            if (rows != null && !rows.isEmpty())
            {
                return rows;
            }
        }
        return WorkLicensePrice.builtinTiers(work.getPriceNonExclusive(), work.getPriceExclusive(),
                work.getPriceAdaptation());
    }

    @Override
    public List<SysWork> selectBookstoreList(SysWork query)
    {
        List<SysWork> works = workMapper.selectBookstoreList(query);
        fillTags(works);
        return works;
    }

    @Override
    public SysWork selectBookstoreById(Long workId)
    {
        SysWork work = workMapper.selectBookstoreById(workId);
        if (work != null)
        {
            fillTags(List.of(work));
        }
        return work;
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

    @Transactional(rollbackFor = Exception.class)
    @Override
    public int updateWorkStatus(SysWork work)
    {
        // 上架前置：定价不完整的作品对读者不可交易，禁止管理端直接上架
        if ("on_shelf".equals(work.getStatus()))
        {
            SysWork db = workMapper.selectWorkById(work.getWorkId());
            if (db == null)
            {
                throw new ServiceException("作品不存在");
            }
            try
            {
                WorkShelfPricingGuard.requirePublishable(db, resolveLicensePrices(db));
            }
            catch (IllegalArgumentException e)
            {
                throw new ServiceException(e.getMessage());
            }
        }
        // 防御性裁剪：只放行 status
        SysWork update = new SysWork();
        update.setWorkId(work.getWorkId());
        update.setStatus(work.getStatus());
        update.setUpdateBy(work.getUpdateBy());
        int rows = workMapper.updateWorkStatus(update);
        // 业务联动：下架即关闭交易（trade_enabled=0），保证已下架作品不可交易
        if ("off_shelf".equals(work.getStatus()))
        {
            SysWork trade = new SysWork();
            trade.setWorkId(work.getWorkId());
            trade.setTradeEnabled("0");
            trade.setUpdateBy(work.getUpdateBy());
            workMapper.updateWorkTradeEnabled(trade);
        }
        return rows;
    }

    @Override
    public int updateWorkTradeEnabled(SysWork work)
    {
        // 前置校验：开启交易要求作品已上架，防止「已下架仍可交易」
        if ("1".equals(work.getTradeEnabled()))
        {
            SysWork db = workMapper.selectBookstoreById(work.getWorkId());
            if (db == null)
            {
                throw new ServiceException("作品不存在");
            }
            if (!"on_shelf".equals(db.getStatus()))
            {
                throw new ServiceException("作品未上架，不能开启交易");
            }
        }
        // 防御性裁剪：只放行 tradeEnabled
        SysWork update = new SysWork();
        update.setWorkId(work.getWorkId());
        update.setTradeEnabled(work.getTradeEnabled());
        update.setUpdateBy(work.getUpdateBy());
        return workMapper.updateWorkTradeEnabled(update);
    }

    @Override
    public int updateWorkExtJson(SysWork work)
    {
        // 防御性裁剪：只放行 extJson
        SysWork update = new SysWork();
        update.setWorkId(work.getWorkId());
        update.setExtJson(work.getExtJson());
        update.setUpdateBy(work.getUpdateBy());
        return workMapper.updateWorkExtJson(update);
    }
}

