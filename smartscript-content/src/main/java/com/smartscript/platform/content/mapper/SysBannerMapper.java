package com.smartscript.platform.content.mapper;

import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import com.smartscript.platform.content.domain.SysBanner;

/**
 * Banner 数据层
 *
 * 依据：云端 script_platform_dev 库 sys_banner 表。
 *
 * @author xiangsipeng
 */
public interface SysBannerMapper
{
    /**
     * App 首页 Banner 轮播列表（只读）
     *
     * 固定条件：status = 'on'，且在展示时间窗内（start_time 为空或已到，end_time 为空或未过）。
     *
     * @param query 查询条件（position 精确，可选）
     * @return Banner集合（按 sort_order 升序）
     */
    public List<SysBanner> selectAppBannerList(SysBanner query);

    /**
     * 通过BannerID查询详情
     *
     * @param bannerId BannerID
     * @return Banner对象
     */
    public SysBanner selectBannerById(Long bannerId);

    /** 批量按 BannerID 查询，避免轮播素材装配 N+1。 */
    public List<SysBanner> selectBannersByIds(@Param("bannerIds") Collection<Long> bannerIds);
}
