package com.smartscript.platform.trade.mapper;

import java.util.List;
import com.smartscript.platform.trade.domain.SysWork;

public interface SysWorkMapper
{
    List<SysWork> selectTradeWorkList(SysWork work);
    SysWork selectWorkById(Long workId);
    int updateTradeSettings(SysWork work);

    /** 按授权档位 key 取作者定价；没有该档位时返回 null。 */
    @org.apache.ibatis.annotations.Select(
        "SELECT price FROM sys_work_license_price WHERE work_id = #{workId} AND license_key = #{licenseKey}")
    java.math.BigDecimal selectLicensePrice(@org.apache.ibatis.annotations.Param("workId") Long workId,
            @org.apache.ibatis.annotations.Param("licenseKey") String licenseKey);
}
