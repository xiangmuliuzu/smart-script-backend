package com.smartscript.platform.content.domain;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 作品授权定价档位（sys_work_license_price）。
 *
 * 内置三档 key 固定为 non_exclusive / exclusive / adaptation，作者新增档位使用 c 开头的 key。
 */
public class WorkLicensePrice implements Serializable
{
    private static final long serialVersionUID = 1L;

    public static final String KEY_NON_EXCLUSIVE = "non_exclusive";
    public static final String KEY_EXCLUSIVE = "exclusive";
    public static final String KEY_ADAPTATION = "adaptation";

    private Long id;
    private Long workId;
    private String licenseKey;
    private String licenseName;
    private BigDecimal price;
    private Integer sort;

    public WorkLicensePrice()
    {
    }

    public WorkLicensePrice(String licenseKey, String licenseName, BigDecimal price, Integer sort)
    {
        this.licenseKey = licenseKey;
        this.licenseName = licenseName;
        this.price = price;
        this.sort = sort;
    }

    /** 旧数据没有档位表记录时，按 sys_work 三列合成展示用档位。 */
    public static List<WorkLicensePrice> builtinTiers(BigDecimal nonExclusive, BigDecimal exclusive, BigDecimal adaptation)
    {
        List<WorkLicensePrice> list = new ArrayList<>();
        if (nonExclusive != null)
        {
            list.add(new WorkLicensePrice(KEY_NON_EXCLUSIVE, "非独家授权", nonExclusive, list.size() + 1));
        }
        if (exclusive != null)
        {
            list.add(new WorkLicensePrice(KEY_EXCLUSIVE, "独家授权", exclusive, list.size() + 1));
        }
        if (adaptation != null)
        {
            list.add(new WorkLicensePrice(KEY_ADAPTATION, "改编授权", adaptation, list.size() + 1));
        }
        return list;
    }

    public Long getId()
    {
        return id;
    }

    public void setId(Long id)
    {
        this.id = id;
    }

    public Long getWorkId()
    {
        return workId;
    }

    public void setWorkId(Long workId)
    {
        this.workId = workId;
    }

    public String getLicenseKey()
    {
        return licenseKey;
    }

    public void setLicenseKey(String licenseKey)
    {
        this.licenseKey = licenseKey;
    }

    public String getLicenseName()
    {
        return licenseName;
    }

    public void setLicenseName(String licenseName)
    {
        this.licenseName = licenseName;
    }

    public BigDecimal getPrice()
    {
        return price;
    }

    public void setPrice(BigDecimal price)
    {
        this.price = price;
    }

    public Integer getSort()
    {
        return sort;
    }

    public void setSort(Integer sort)
    {
        this.sort = sort;
    }
}
