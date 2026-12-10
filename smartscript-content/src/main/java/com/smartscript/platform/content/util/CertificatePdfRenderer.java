package com.smartscript.platform.content.util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.smartscript.platform.content.domain.SysCopyrightCert;

/**
 * 版权电子证书 PDF 渲染器（openhtmltopdf，横版 A4）。
 * <p>
 * 中文字体定位顺序与合同渲染一致：系统属性 smartscript.cert.pdf.font
 * → classpath fonts/contract-cjk.ttf → Windows 等线 → Linux 常见中文字体。
 * 找不到字体时 openhtmltopdf 用内置兜底字体，中文可能显示异常（仅告警不阻断）。
 */
@Component
public class CertificatePdfRenderer
{
    private static final Logger log = LoggerFactory.getLogger(CertificatePdfRenderer.class);

    private static final String CLASSPATH_FONT = "/fonts/contract-cjk.ttf";

    private volatile Path cachedFont;

    private volatile boolean resolved;

    /** 按证书记录渲染一页横版证书 PDF。 */
    public byte[] renderCertificate(SysCopyrightCert cert) throws IOException
    {
        PdfRendererBuilder builder = new PdfRendererBuilder();
        builder.useFastMode();
        Path font = resolveChineseFont();
        if (font != null)
        {
            builder.useFont(font.toFile(), "CertCjk");
        }
        builder.withHtmlContent(buildHtml(cert), null);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        builder.toStream(output);
        builder.run();
        return output.toByteArray();
    }

    static String buildHtml(SysCopyrightCert cert)
    {
        String certNo = escape(text(cert.getCertNo()));
        String workName = escape(text(cert.getWorkName()));
        String userName = escape(text(cert.getUserName()));
        String applyTime = dateText(cert.getApplyTime());
        String certTime = dateText(cert.getCertTime());
        String hash = escape(text(cert.getBlockchainHash()));
        return "<!DOCTYPE html><html><head><meta charset=\"UTF-8\"/>"
                + "<style>"
                + "@page { size: 297mm 210mm; margin: 0; }"
                + "body { margin: 0; font-family: 'CertCjk', serif; color: #2b2b2b; }"
                + ".cert { position: relative; width: 249mm; height: 162mm; margin: 24mm auto 0 auto;"
                + " border: 2.5pt solid #8a6d3b; padding: 4mm; }"
                + ".inner { border: 0.75pt solid #8a6d3b; height: 100%; padding: 10mm 16mm;"
                + " box-sizing: border-box; position: relative; }"
                + ".no { text-align: right; font-size: 11pt; color: #555; letter-spacing: 1pt; }"
                + ".title { text-align: center; font-size: 30pt; font-weight: bold; color: #7a5c2e;"
                + " letter-spacing: 6pt; margin-top: 6mm; }"
                + ".subtitle { text-align: center; font-size: 9pt; color: #999; letter-spacing: 2pt;"
                + " margin-top: 2mm; }"
                + ".rule { border-top: 1pt solid #8a6d3b; margin: 6mm 10mm 0 10mm; }"
                + ".statement { text-align: center; font-size: 12pt; color: #444; margin-top: 6mm; }"
                + "table.fields { margin: 7mm auto 0 auto; border-collapse: collapse; font-size: 13pt; }"
                + "table.fields td { padding: 2.2mm 4mm; vertical-align: top; }"
                + "td.k { color: #7a5c2e; font-weight: bold; white-space: nowrap; text-align: right; }"
                + "td.v { color: #222; }"
                + ".hash { font-size: 9.5pt; color: #666; word-break: break-all; }"
                + ".foot { position: absolute; left: 16mm; right: 16mm; bottom: 9mm; font-size: 11.5pt;"
                + " color: #444; }"
                + ".foot .org { float: left; }"
                + ".foot .date { float: right; margin-right: 44mm; }"
                + ".seal { position: absolute; right: 14mm; bottom: 13mm; width: 36mm; height: 36mm;"
                + " border: 2pt solid #b03a2e; border-radius: 50%; color: #b03a2e; text-align: center;"
                + " font-size: 11pt; line-height: 1.5; padding-top: 8mm; box-sizing: border-box;"
                + " opacity: 0.88; }"
                + "</style></head><body>"
                + "<div class=\"cert\"><div class=\"inner\">"
                + "<div class=\"no\">证书编号：" + certNo + "</div>"
                + "<div class=\"title\">作品著作权登记证书</div>"
                + "<div class=\"subtitle\">CERTIFICATE OF COPYRIGHT REGISTRATION</div>"
                + "<div class=\"rule\"></div>"
                + "<div class=\"statement\">兹证明下述作品已在本平台完成著作权登记，特发此证。</div>"
                + "<table class=\"fields\">"
                + row("作品名称", workName)
                + row("权利人", userName)
                + row("申请时间", applyTime)
                + row("发证时间", certTime)
                + "<tr><td class=\"k\">区块链哈希</td><td class=\"v hash\">" + hash + "</td></tr>"
                + "</table>"
                + "<div class=\"foot\"><span class=\"org\">发证机构：智能剧本创作平台</span>"
                + "<span class=\"date\">" + certTime + "</span></div>"
                + "<div class=\"seal\">智能剧本<br/>创作平台<br/>电子证书</div>"
                + "</div></div>"
                + "</body></html>";
    }

    private static String row(String label, String value)
    {
        return "<tr><td class=\"k\">" + label + "</td><td class=\"v\">" + value + "</td></tr>";
    }

    private static String text(String value)
    {
        return value == null ? "" : value.trim();
    }

    private static String dateText(Date date)
    {
        return date == null ? "—" : new SimpleDateFormat("yyyy-MM-dd").format(date);
    }

    private static String escape(String value)
    {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private Path resolveChineseFont() throws IOException
    {
        if (resolved)
        {
            return cachedFont;
        }
        synchronized (this)
        {
            if (resolved)
            {
                return cachedFont;
            }
            cachedFont = findChineseFont();
            resolved = true;
            if (cachedFont != null)
            {
                log.info("证书 PDF 中文字体: {}", cachedFont);
            }
            else
            {
                log.warn("未找到证书 PDF 中文字体，中文内容可能无法正确渲染。"
                        + "可通过系统属性 smartscript.cert.pdf.font 或 classpath fonts/contract-cjk.ttf 指定");
            }
        }
        return cachedFont;
    }

    private Path findChineseFont() throws IOException
    {
        String configured = System.getProperty("smartscript.cert.pdf.font");
        if (configured != null && !configured.isBlank())
        {
            Path configuredPath = Paths.get(configured);
            if (Files.isRegularFile(configuredPath))
            {
                return configuredPath;
            }
        }
        Path fromClasspath = extractClasspathFont();
        if (fromClasspath != null)
        {
            return fromClasspath;
        }
        List<Path> candidates = new ArrayList<>();
        candidates.add(Paths.get("C:/Windows/Fonts/Deng.ttf"));
        candidates.add(Paths.get("/usr/share/fonts/truetype/wqy/wqy-zenhei.ttf"));
        candidates.add(Paths.get("/usr/share/fonts/truetype/arphic/uming.ttf"));
        return candidates.stream().filter(Files::isRegularFile).findFirst().orElse(null);
    }

    private Path extractClasspathFont() throws IOException
    {
        try (InputStream in = CertificatePdfRenderer.class.getResourceAsStream(CLASSPATH_FONT))
        {
            if (in == null)
            {
                return null;
            }
            Path target = Files.createTempFile("cert-cjk", ".ttf");
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            target.toFile().deleteOnExit();
            return target;
        }
    }
}
