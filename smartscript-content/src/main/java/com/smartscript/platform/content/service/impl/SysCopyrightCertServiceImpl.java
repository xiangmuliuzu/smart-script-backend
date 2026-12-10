package com.smartscript.platform.content.service.impl;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Date;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import com.ruoyi.common.config.RuoYiConfig;
import com.ruoyi.framework.storage.ProfileStorageService;
import com.smartscript.platform.content.domain.SysCopyrightCert;
import com.smartscript.platform.content.domain.SysCopyrightApplication;
import com.smartscript.platform.content.mapper.SysCopyrightCertMapper;
import com.smartscript.platform.content.service.ISysCopyrightCertService;
import com.smartscript.platform.content.util.CertificatePdfRenderer;

/**
 * 版权电子证书Service业务层处理
 * 
 * 功能：
 * 1. 查询证书列表
 * 2. 查看证书详情
 * 3. 下载证书文件
 * 4. 从版权申请自动创建证书（当申请状态变为 certificated 时）
 * 
 * @author SmartScript Team
 * @since 2024-01
 */
@Service
public class SysCopyrightCertServiceImpl implements ISysCopyrightCertService
{
    private static final Logger log = LoggerFactory.getLogger(SysCopyrightCertServiceImpl.class);
    
    @Autowired
    private SysCopyrightCertMapper certMapper;

    @Autowired
    private CertificatePdfRenderer certificatePdfRenderer;

    @Autowired
    private ProfileStorageService profileStorageService;

    @Override
    public List<SysCopyrightCert> selectCertList(String status, String keyword)
    {
        return certMapper.selectCertList(status, keyword);
    }

    @Override
    public List<SysCopyrightCert> selectCertListByUserId(Long userId, String status, String keyword)
    {
        return certMapper.selectCertListByUserId(userId, status, keyword);
    }

    @Override
    public SysCopyrightCert selectCertById(Long certId)
    {
        return certMapper.selectCertById(certId);
    }

    /**
     * 下载证书 PDF（按证书记录实时渲染；作品名称/权利人由 selectCertById 联表带出）。
     */
    @Override
    public byte[] downloadCert(Long certId)
    {
        SysCopyrightCert cert = certMapper.selectCertById(certId);
        if (cert == null) {
            log.error("证书不存在, certId={}", certId);
            throw new RuntimeException("证书不存在");
        }
        try
        {
            return certificatePdfRenderer.renderCertificate(cert);
        }
        catch (IOException e)
        {
            log.error("证书 PDF 生成失败, certId={}", certId, e);
            throw new RuntimeException("证书文件生成失败", e);
        }
    }

    /**
     * 证书文件可访问地址：真实文件地址原样返回；缺失或 Mock 地址时生成 PDF
     * 落盘到 profile/uploadPath/copyright 并同步存储，返回 /profile 相对路径，
     * 供 APP/创作者端免鉴权直链拉取（与上传素材同一分发口径）。
     */
    @Override
    public String ensureCertificateFileUrl(SysCopyrightCert cert)
    {
        if (cert == null)
        {
            return null;
        }
        String stored = cert.getCertUrl();
        if (stored != null && !stored.isBlank() && !isMockCertUrl(stored))
        {
            return stored;
        }
        try
        {
            byte[] pdf = certificatePdfRenderer.renderCertificate(cert);
            String relative = "/profile/copyright/cert-" + cert.getCertId() + ".pdf";
            Path target = Paths.get(RuoYiConfig.getUploadPath(), "copyright",
                    "cert-" + cert.getCertId() + ".pdf");
            Files.createDirectories(target.getParent());
            Files.write(target, pdf);
            profileStorageService.publishUrl(relative);
            log.info("证书 PDF 已生成落盘: certId={}, path={}", cert.getCertId(), relative);
            return relative;
        }
        catch (Exception e)
        {
            log.warn("证书 PDF 生成落盘失败, certId={}, 回退存量地址", cert.getCertId(), e);
            return stored;
        }
    }

    private static boolean isMockCertUrl(String url)
    {
        String value = url.trim().toLowerCase();
        return value.startsWith("http://mock") || value.startsWith("https://mock")
                || value.contains("mock-cert");
    }

    /**
     * 从版权申请创建电子证书
     * 当申请状态变为 certificated 时自动调用此方法
     * 
     * @param application 版权申请对象（必须包含 certNo、certUrl、certTime 等证书信息）
     * @return 创建的记录数
     */
    @Override
    public int createCertFromApplication(SysCopyrightApplication application)
    {
        SysCopyrightCert cert = ensureCertFromApplication(application);
        return cert == null ? 0 : 1;
    }

    @Override
    public SysCopyrightCert ensureCertFromApplication(SysCopyrightApplication application)
    {
        if (application == null || application.getWorkId() == null || application.getUserId() == null)
        {
            return null;
        }
        log.info("从版权申请创建电子证书: applyId={}, certNo={}",
                 application.getApplyId(), application.getCertNo());

        SysCopyrightCert existingCert = certMapper.selectCertByWorkId(application.getWorkId());
        if (existingCert != null)
        {
            log.warn("作品 {} 的证书已存在，跳过创建, certId={}", application.getWorkId(), existingCert.getCertId());
            return existingCert;
        }

        SysCopyrightCert cert = new SysCopyrightCert();
        cert.setWorkId(application.getWorkId());
        cert.setUserId(application.getUserId());
        cert.setCertNo(application.getCertNo());
        cert.setCertUrl(application.getCertUrl());
        cert.setStatus("issued");
        cert.setApplyTime(application.getCreateTime());
        cert.setCertTime(application.getCertTime() != null ? application.getCertTime() : new Date());
        cert.setBlockchainHash(generateBlockchainHash(application));

        int result = certMapper.insertCert(cert);
        if (result <= 0 || cert.getCertId() == null)
        {
            log.error("电子证书创建失败: applyId={}", application.getApplyId());
            return null;
        }
        log.info("电子证书创建完成: certId={}, certNo={}", cert.getCertId(), cert.getCertNo());
        return cert;
    }
    
    /**
     * 生成区块链哈希
     * 模拟实现：基于时间戳和申请ID生成十六进制哈希
     * 实际应该是提交到区块链后返回的交易哈希
     * 
     * @param application 版权申请
     * @return 区块链哈希值（0x开头的十六进制字符串）
     */
    private String generateBlockchainHash(SysCopyrightApplication application)
    {
        // 模拟生成区块链哈希
        // 实际应该是提交到区块链后返回的交易哈希
        return String.format("0x%s%s", 
            Long.toHexString(System.currentTimeMillis()),
            Integer.toHexString(application.getApplyId().intValue()));
    }
}
