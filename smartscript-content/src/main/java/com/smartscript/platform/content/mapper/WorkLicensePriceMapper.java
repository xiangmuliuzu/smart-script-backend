package com.smartscript.platform.content.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Param;
import com.smartscript.platform.content.domain.WorkLicensePrice;

/**
 * 作品授权定价档位 数据层（sys_work_license_price）。
 */
public interface WorkLicensePriceMapper
{
    List<WorkLicensePrice> selectByWorkId(Long workId);

    int deleteByWorkId(Long workId);

    int batchInsert(@Param("list") List<WorkLicensePrice> list);
}
