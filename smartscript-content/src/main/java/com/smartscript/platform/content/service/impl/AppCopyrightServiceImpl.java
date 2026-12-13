package com.smartscript.platform.content.service.impl;

import java.util.*;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.smartscript.platform.content.domain.*;
import com.smartscript.platform.content.dto.AppPageResult;
import com.smartscript.platform.content.dto.copyright.*;
import com.smartscript.platform.content.mapper.*;
import com.smartscript.platform.content.service.*;
import com.smartscript.platform.content.util.CopyrightStatusUtil;
import com.ruoyi.common.utils.StringUtils;

/**
 * App 端版权管理服务实现。
 */
@Service
public class AppCopyrightServiceImpl implements IAppCopyrightService
{
    private static final Logger log = LoggerFactory.getLogger(AppCopyrightServiceImpl.class);

    private final ISysCopyrightApplicationService copyrightApplicationService;
    private final ISysCopyrightCertService copyrightCertService;
    private final ISysCopyrightCenterConfigService centerConfigService;
    private final ISysWorkService workService;
    private final ICopyrightPayOrderService copyrightPayOrderService;
    private final ICopyrightThirdPartyMessageService thirdPartyMessageService;

    /** 版权中心配置表体量极小且低频变更，短 TTL 内存缓存避免列表循环查库。 */
    private static final long CENTER_CACHE_TTL_MS = 60_000L;
    private volatile Map<String, SysCopyrightCenterConfig> centerConfigCache;
    private volatile long centerConfigCacheExpireAt;

    public AppCopyrightServiceImpl(
            ISysCopyrightApplicationService copyrightApplicationService,
            ISysCopyrightCertService copyrightCertService,
            ISysCopyrightCenterConfigService centerConfigService,
            ISysWorkService workService,
            ICopyrightPayOrderService copyrightPayOrderService,
            ICopyrightThirdPartyMessageService thirdPartyMessageService)
    {
        this.copyrightApplicationService = copyrightApplicationService;
        this.copyrightCertService = copyrightCertService;
        this.centerConfigService = centerConfigService;
        this.workService = workService;
        this.copyrightPayOrderService = copyrightPayOrderService;
        this.thirdPartyMessageService = thirdPartyMessageService;
    }

    @Override
    public AppPageResult<AppCopyrightApplicationDto> getMyApplications(
            Long userId, String status, String workName, Integer pageNum, Integer pageSize)
    {
        log.info("查询用户版权申请列表: userId={}, status={}, workName={}, pageNum={}, pageSize={}", 
                 userId, status, workName, pageNum, pageSize);
        thirdPartyMessageService.closeOverdueSupplements();

        int safePageNum = (pageNum != null && pageNum > 0) ? pageNum : 1;
        int safePageSize = (pageSize != null && pageSize > 0) ? Math.min(100, pageSize) : 10;
        int offset = (int) Math.min(Integer.MAX_VALUE, (long) (safePageNum - 1) * safePageSize);
        boolean unpaidOnly = CopyrightStatusUtil.STATUS_UNPAID.equals(status);
        long unpaidTotal = 0;
        List<AppCopyrightApplicationDto> rows = new ArrayList<>(safePageSize);

        List<AppCopyrightPayOrderDto> unpaidOrders = Collections.emptyList();
        // 全部按「待付款支付单、已登记申请」顺序分页，只有跨过分界的页面需要两组数据。
        if (unpaidOnly || StringUtils.isBlank(status))
        {
            AppPageResult<AppCopyrightPayOrderDto> unpaid = copyrightPayOrderService
                    .pageOpenPayOrders(userId, workName, offset, safePageSize);
            unpaidTotal = unpaid.getTotal();
            unpaidOrders = unpaid.getList() == null ? Collections.emptyList() : unpaid.getList();
            if (unpaidOnly)
            {
                Map<Long, SysWork> workMap = loadWorkSummaries(unpaidOrders, Collections.emptyList());
                for (AppCopyrightPayOrderDto order : unpaidOrders)
                {
                    rows.add(convertPayOrderToApplicationDto(order, workMap));
                }
                return new AppPageResult<>(unpaidTotal, rows);
            }
        }

        SysCopyrightApplication query = new SysCopyrightApplication();
        query.setUserId(userId);
        if (StringUtils.isNotBlank(status))
        {
            query.setStatus(status);
        }
        if (StringUtils.isNotBlank(workName))
        {
            query.setWorkName(workName);
        }

        int remaining = safePageSize - unpaidOrders.size();
        if (remaining <= 0)
        {
            Map<Long, SysWork> workMap = loadWorkSummaries(unpaidOrders, Collections.emptyList());
            for (AppCopyrightPayOrderDto order : unpaidOrders)
            {
                rows.add(convertPayOrderToApplicationDto(order, workMap));
            }
            long applicationTotal = PageHelper.count(() -> copyrightApplicationService.selectCopyrightApplicationList(query));
            return new AppPageResult<>(unpaidTotal + applicationTotal, rows);
        }
        PageHelper.offsetPage((int) Math.max(0, offset - unpaidTotal), remaining);
        List<SysCopyrightApplication> applications = copyrightApplicationService.selectCopyrightApplicationList(query);
        long applicationTotal = new PageInfo<>(applications).getTotal();

        // 一次批量拉齐本页所需的作品摘要、支付单 workType 与版权中心配置映射，消除列表 6N+1 查询
        Map<Long, SysWork> workMap = loadWorkSummaries(unpaidOrders, applications);
        Map<Long, String> payOrderWorkTypes = loadPayOrderWorkTypes(userId, applications);
        Map<String, SysCopyrightCenterConfig> centerMap = loadCenterConfigMap();

        for (AppCopyrightPayOrderDto order : unpaidOrders)
        {
            rows.add(convertPayOrderToApplicationDto(order, workMap));
        }
        for (SysCopyrightApplication application : applications)
        {
            rows.add(convertToApplicationDto(application, workMap, payOrderWorkTypes, centerMap));
        }
        return new AppPageResult<>(unpaidTotal + applicationTotal, rows);
    }

    @Override
    public AppCopyrightApplicationDto getApplicationDetail(Long applyId, Long userId)
    {
        log.info("查询版权申请详情: applyId={}, userId={}", applyId, userId);
        thirdPartyMessageService.closeOverdueSupplements();

        SysCopyrightApplication application = copyrightApplicationService.selectCopyrightApplicationByApplyId(applyId);
        if (application == null || !userId.equals(application.getUserId()))
        {
            return null;
        }

        AppCopyrightApplicationDto dto = convertToApplicationDto(application);
        dto.setOpenSupplement(thirdPartyMessageService.getOpenSupplement(applyId));
        dto.setThirdPartyMessages(thirdPartyMessageService.listMessagesByApplyId(applyId));
        return dto;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submitSupplement(Long userId, Long applyId, AppCopyrightSupplementRequest request)
    {
        return thirdPartyMessageService.submitSupplement(userId, applyId, request);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> syncApplicationStatus(Long userId, Long applyId)
    {
        SysCopyrightApplication application = copyrightApplicationService.selectCopyrightApplicationByApplyId(applyId);
        if (application == null || !userId.equals(application.getUserId()))
        {
            throw new IllegalArgumentException("申请不存在");
        }
        // 与 Admin 状态查询共用：MockCopyrightCenterApiServiceImpl → 可能落补正单
        copyrightApplicationService.syncApplicationStatus(applyId);
        AppCopyrightApplicationDto dto = getApplicationDetail(applyId, userId);
        Map<String, Object> result = new HashMap<>();
        result.put("applyId", applyId);
        if (dto != null)
        {
            result.put("status", dto.getDisplayStatus() != null ? dto.getDisplayStatus() : dto.getStatus());
            result.put("statusText", dto.getDisplayStatusText());
            result.put("supplementDeadline", dto.getSupplementDeadline());
            result.put("supplementNotice", dto.getSupplementNotice());
        }
        return result;
    }

    @Override
    public AppCopyrightFeeQuoteDto quoteFee(Long userId, Long workId, String copyrightCenter)
    {
        return copyrightPayOrderService.quoteFee(userId, workId, copyrightCenter);
    }

    @Override
    public AppCopyrightPayOrderDto createPayOrder(Long userId, AppCopyrightApplyRequest request)
    {
        return copyrightPayOrderService.createPayOrder(userId, request);
    }

    @Override
    public AppCopyrightPayOrderDto createResubmitPayOrder(Long userId, AppCopyrightResubmitRequest request)
    {
        return copyrightPayOrderService.createResubmitPayOrder(userId, request);
    }

    @Override
    public AppCopyrightPayOrderDto getPayOrder(Long payOrderId, Long userId)
    {
        return copyrightPayOrderService.getPayOrder(payOrderId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> directPay(Long userId, Long payOrderId)
    {
        return copyrightPayOrderService.directPay(payOrderId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteApplication(Long applyId, Long userId)
    {
        log.info("删除版权申请: applyId={}, userId={}", applyId, userId);

        // 查询申请记录
        SysCopyrightApplication application = copyrightApplicationService.selectCopyrightApplicationByApplyId(applyId);
        if (application == null)
        {
            throw new IllegalArgumentException("申请记录不存在");
        }
        if (!userId.equals(application.getUserId()))
        {
            throw new IllegalArgumentException("无权限删除该申请");
        }
        if (!"pending".equals(application.getStatus()))
        {
            throw new IllegalArgumentException("只有待审核状态的申请才能删除");
        }

        // 执行删除
        copyrightApplicationService.deleteCopyrightApplicationByApplyId(applyId);
        log.info("删除版权申请成功: applyId={}", applyId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateApplication(Long applyId, Long userId, AppCopyrightApplyRequest request)
    {
        log.info("更新版权申请: applyId={}, userId={}, workId={}", applyId, userId, request.getWorkId());

        // 查询申请记录
        SysCopyrightApplication application = copyrightApplicationService.selectCopyrightApplicationByApplyId(applyId);
        if (application == null)
        {
            throw new IllegalArgumentException("申请记录不存在");
        }
        if (!userId.equals(application.getUserId()))
        {
            throw new IllegalArgumentException("无权限修改该申请");
        }
        if (!"pending".equals(application.getStatus()))
        {
            throw new IllegalArgumentException("只有待审核状态的申请才能修改");
        }

        // 验证作品是否存在且属于该用户
        SysWork work = workService.selectWorkById(request.getWorkId());
        if (work == null)
        {
            throw new IllegalArgumentException("作品不存在");
        }
        if (!userId.equals(work.getAuthorId()))
        {
            throw new IllegalArgumentException("无权限申请该作品版权");
        }

        // 验证版权中心配置
        SysCopyrightCenterConfig centerConfig = findCenterByCode(request.getCopyrightCenter());
        if (centerConfig == null || !"enabled".equals(centerConfig.getStatus()))
        {
            throw new IllegalArgumentException("版权中心不可用");
        }

        // 更新申请记录
        application.setWorkId(request.getWorkId());
        application.setConfigId(centerConfig.getConfigId());
        application.setCopyrightCenter(centerConfig.getCenterCode());
        application.setRemark(request.getRemark());
        
        // 更新申请材料文件URL
        if (request.getFileUrl() != null && !request.getFileUrl().isEmpty()) {
            application.setAttachmentUrl(request.getFileUrl());
        }

        copyrightApplicationService.updateCopyrightApplication(application);
        log.info("更新版权申请成功: applyId={}", applyId);
    }

    @Override
    public AppPageResult<AppCopyrightCertDto> getMyCertificates(
            Long userId, String workName, Integer pageNum, Integer pageSize)
    {
        log.info("查询用户版权证书列表: userId={}, workName={}", userId, workName);

        // 安全处理分页参数
        int safePageNum = (pageNum != null && pageNum > 0) ? pageNum : 1;
        int safePageSize = (pageSize != null && pageSize > 0) ? pageSize : 10;

        // 分页查询 - 使用按userId过滤的方法
        PageHelper.startPage(safePageNum, safePageSize);
        List<SysCopyrightCert> list = copyrightCertService.selectCertListByUserId(userId, null, workName);
        PageInfo<SysCopyrightCert> pageInfo = new PageInfo<>(list);

        log.info("查询结果: total={}, listSize={}", pageInfo.getTotal(), list.size());

        // 转换 DTO
        List<AppCopyrightCertDto> dtoList = list.stream()
                .map(this::convertToCertDto)
                .collect(Collectors.toList());

        return new AppPageResult<>((int) pageInfo.getTotal(), dtoList);
    }

    @Override
    public AppCopyrightCertDto getCertificateDetail(Long certId, Long userId)
    {
        log.info("查询版权证书详情: certId={}, userId={}", certId, userId);

        SysCopyrightCert cert = copyrightCertService.selectCertById(certId);
        if (cert == null || !userId.equals(cert.getUserId()))
        {
            return null;
        }

        return convertToCertDto(cert);
    }

    @Override
    public AppCopyrightCertDownloadDto downloadCertificate(Long certId, Long userId)
    {
        log.info("下载版权证书: certId={}, userId={}", certId, userId);

        SysCopyrightCert cert = copyrightCertService.selectCertById(certId);
        if (cert == null || !userId.equals(cert.getUserId()))
        {
            return null;
        }

        // 中心未回填真实文件（或 Mock 地址）时按证书内容生成 PDF 落盘，保证下载到的是正式证书版式
        String url = copyrightCertService.ensureCertificateFileUrl(cert);
        if (StringUtils.isBlank(url))
        {
            throw new IllegalArgumentException("证书文件不存在");
        }

        return new AppCopyrightCertDownloadDto(url);
    }

    @Override
    public List<AppCopyrightCenterDto> getActiveCenters()
    {
        log.info("查询可用版权中心列表");

        List<SysCopyrightCenterConfig> configs = centerConfigService.getActiveCenterList();
        
        return configs.stream()
                .map(config -> new AppCopyrightCenterDto(config.getCenterCode(), config.getCenterName()))
                .collect(Collectors.toList());
    }

    // ==================== 私有辅助方法 ====================

    private Map<Long, SysWork> loadWorkSummaries(List<AppCopyrightPayOrderDto> unpaidOrders,
            List<SysCopyrightApplication> applications)
    {
        if (workService == null)
        {
            return Collections.emptyMap();
        }
        Set<Long> workIds = new HashSet<>();
        for (AppCopyrightPayOrderDto order : unpaidOrders)
        {
            if (order != null && order.getWorkId() != null)
            {
                workIds.add(order.getWorkId());
            }
        }
        for (SysCopyrightApplication app : applications)
        {
            if (app != null && app.getWorkId() != null)
            {
                workIds.add(app.getWorkId());
            }
        }
        if (workIds.isEmpty())
        {
            return Collections.emptyMap();
        }
        Map<Long, SysWork> loaded = workService.selectWorkSummariesByIds(workIds);
        return loaded == null ? Collections.emptyMap() : loaded;
    }

    private Map<Long, String> loadPayOrderWorkTypes(Long userId, List<SysCopyrightApplication> applications)
    {
        if (copyrightPayOrderService == null || userId == null || applications == null || applications.isEmpty())
        {
            return Collections.emptyMap();
        }
        Set<Long> payOrderIds = new HashSet<>();
        for (SysCopyrightApplication app : applications)
        {
            if (app != null && app.getPayOrderId() != null)
            {
                payOrderIds.add(app.getPayOrderId());
            }
        }
        if (payOrderIds.isEmpty())
        {
            return Collections.emptyMap();
        }
        Map<Long, String> loaded = copyrightPayOrderService.selectWorkTypesByPayOrderIds(userId, payOrderIds);
        return loaded == null ? Collections.emptyMap() : loaded;
    }

    /**
     * 待支付单转列表项（status=unpaid，尚无 applyId）。
     */
    private AppCopyrightApplicationDto convertPayOrderToApplicationDto(AppCopyrightPayOrderDto order,
            Map<Long, SysWork> workMap)
    {
        AppCopyrightApplicationDto dto = new AppCopyrightApplicationDto();
        dto.setApplyId(null);
        dto.setApplyNo(order.getPayNo());
        dto.setWorkId(order.getWorkId());
        dto.setWorkName(order.getWorkName());
        dto.setWorkType(order.getWorkType());
        dto.setCopyrightCenter(order.getCopyrightCenter());
        dto.setCenterName(order.getCenterName());
        dto.setStatus(CopyrightStatusUtil.STATUS_UNPAID);
        dto.setDisplayStatus(CopyrightStatusUtil.STATUS_UNPAID);
        dto.setDisplayStatusText(CopyrightStatusUtil.toDisplayStatusText(CopyrightStatusUtil.STATUS_UNPAID));
        dto.setWordCount(order.getWordCount());
        dto.setFeeAmount(order.getFeeAmount());
        dto.setPayOrderId(order.getPayOrderId());
        dto.setCreateTime(order.getCreateTime());
        if (order.getWorkId() != null)
        {
            SysWork work = workMap.get(order.getWorkId());
            if (work != null)
            {
                dto.setWorkSummary(work.getSummary());
                dto.setWorkCoverUrl(work.getCover());
            }
        }
        return dto;
    }

    /**
     * 转换为申请 DTO（详情入口：单条查库）。
     */
    private AppCopyrightApplicationDto convertToApplicationDto(SysCopyrightApplication application)
    {
        Map<Long, SysWork> workMap = application.getWorkId() == null
                ? Collections.emptyMap()
                : loadWorkSummaries(Collections.emptyList(), List.of(application));
        Map<Long, String> workTypeMap = application.getPayOrderId() == null || application.getUserId() == null
                ? Collections.emptyMap()
                : loadPayOrderWorkTypes(application.getUserId(), List.of(application));
        return convertToApplicationDto(application, workMap, workTypeMap, loadCenterConfigMap());
    }

    /**
     * 转换为申请 DTO（批量预取复用版本）。
     */
    private AppCopyrightApplicationDto convertToApplicationDto(SysCopyrightApplication application,
            Map<Long, SysWork> workMap, Map<Long, String> payOrderWorkTypes,
            Map<String, SysCopyrightCenterConfig> centerMap)
    {
        AppCopyrightApplicationDto dto = new AppCopyrightApplicationDto();
        BeanUtils.copyProperties(application, dto);

        if (application.getPayOrderId() != null)
        {
            String workType = payOrderWorkTypes.get(application.getPayOrderId());
            if (workType != null)
            {
                dto.setWorkType(workType);
            }
        }

        // 补充版权中心名称
        if (StringUtils.isNotBlank(application.getCopyrightCenter()))
        {
            SysCopyrightCenterConfig config = centerMap.get(application.getCopyrightCenter());
            if (config == null)
            {
                config = findCenterByCode(application.getCopyrightCenter());
            }
            if (config != null)
            {
                dto.setCenterName(config.getCenterName());
            }
        }

        // 补充作品详细信息
        if (application.getWorkId() != null)
        {
            SysWork work = workMap.get(application.getWorkId());
            if (work != null)
            {
                // 注：SysWork中字段名为summary、cover等，非category、intro等
                dto.setWorkSummary(work.getSummary());
                dto.setWorkCoverUrl(work.getCover());
            }
        }

        // 补充申请材料URL（从application的字段读取并映射到DTO）
        if (StringUtils.isNotBlank(application.getAttachmentUrl())) {
            dto.setWorkFileUrl(application.getAttachmentUrl());
        }
        if (StringUtils.isNotBlank(application.getOriginalityProof())) {
            dto.setOriginalityProof(application.getOriginalityProof());
        }
        if (StringUtils.isNotBlank(application.getAuthorIdentityDoc())) {
            dto.setAuthorIdentityDoc(application.getAuthorIdentityDoc());
        }
        if (StringUtils.isNotBlank(application.getCreationProcess())) {
            dto.setCreationProcess(application.getCreationProcess());
        }
        if (StringUtils.isNotBlank(application.getOtherProof())) {
            dto.setOtherProof(application.getOtherProof());
        }

        dto.setWordCount(application.getWordCount());
        dto.setFeeAmount(application.getFeeAmount());
        dto.setPayOrderId(application.getPayOrderId());
        dto.setSupplementDeadline(application.getSupplementDeadline());
        dto.setSupplementNotice(application.getSupplementNotice());
        dto.setRightsHolderName(application.getRightsHolderName());
        dto.setIdDocType(application.getIdDocType());
        dto.setIdDocNo(application.getIdDocNo());
        dto.setDisplayStatus(CopyrightStatusUtil.toDisplayStatus(application.getStatus()));
        dto.setDisplayStatusText(CopyrightStatusUtil.toDisplayStatusText(application.getStatus()));

        return dto;
    }

    /** 一次加载全部版权中心配置并按 centerCode 缓存 60 秒。 */
    private Map<String, SysCopyrightCenterConfig> loadCenterConfigMap()
    {
        if (centerConfigService == null)
        {
            return Collections.emptyMap();
        }
        long now = System.currentTimeMillis();
        Map<String, SysCopyrightCenterConfig> cached = centerConfigCache;
        if (cached != null && now < centerConfigCacheExpireAt)
        {
            return cached;
        }
        List<SysCopyrightCenterConfig> list = centerConfigService.selectCopyrightCenterConfigList(new SysCopyrightCenterConfig());
        Map<String, SysCopyrightCenterConfig> fresh = new HashMap<>();
        if (list != null)
        {
            for (SysCopyrightCenterConfig cfg : list)
            {
                if (cfg != null && StringUtils.isNotBlank(cfg.getCenterCode()))
                {
                    fresh.putIfAbsent(cfg.getCenterCode(), cfg);
                }
            }
        }
        Map<String, SysCopyrightCenterConfig> unmodifiable = Collections.unmodifiableMap(fresh);
        centerConfigCache = unmodifiable;
        centerConfigCacheExpireAt = now + CENTER_CACHE_TTL_MS;
        return unmodifiable;
    }

    /**
     * 根据代码查找版权中心配置。
     */
    private SysCopyrightCenterConfig findCenterByCode(String centerCode)
    {
        if (StringUtils.isBlank(centerCode) || centerConfigService == null)
        {
            return null;
        }
        SysCopyrightCenterConfig cached = loadCenterConfigMap().get(centerCode);
        if (cached != null)
        {
            return cached;
        }
        SysCopyrightCenterConfig query = new SysCopyrightCenterConfig();
        query.setCenterCode(centerCode);
        List<SysCopyrightCenterConfig> list = centerConfigService.selectCopyrightCenterConfigList(query);
        return list == null || list.isEmpty() ? null : list.get(0);
    }

    /**
     * 转换为证书 DTO。
     */
    private AppCopyrightCertDto convertToCertDto(SysCopyrightCert cert)
    {
        AppCopyrightCertDto dto = new AppCopyrightCertDto();
        BeanUtils.copyProperties(cert, dto);
        return dto;
    }
}
