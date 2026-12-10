package com.smartscript.platform.content.util;

import java.util.Calendar;
import java.util.Date;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import com.smartscript.platform.content.domain.SysCopyrightCert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 版权电子证书 PDF：版式与中文内容（作品名/权利人）必须真实渲染进文件。 */
class CertificatePdfRendererTest
{
    private static Date date(int year, int month, int day)
    {
        Calendar calendar = Calendar.getInstance();
        calendar.set(year, month - 1, day, 10, 30, 0);
        return calendar.getTime();
    }

    private static SysCopyrightCert sampleCert()
    {
        SysCopyrightCert cert = new SysCopyrightCert();
        cert.setCertId(42L);
        cert.setCertNo("BQ20261210-0042");
        cert.setWorkName("雨夜归人");
        cert.setUserName("林澈");
        cert.setBlockchainHash("0xabcdef0123456789abcdef0123456789abcdef01");
        cert.setApplyTime(date(2026, 12, 1));
        cert.setCertTime(date(2026, 12, 10));
        cert.setStatus("issued");
        return cert;
    }

    @Test
    void rendersOnePagePdfWithChineseContent() throws Exception
    {
        byte[] pdf = new CertificatePdfRenderer().renderCertificate(sampleCert());
        java.nio.file.Files.createDirectories(java.nio.file.Paths.get("target"));
        java.nio.file.Files.write(java.nio.file.Paths.get("target/cert-sample.pdf"), pdf);

        assertTrue(pdf.length > 2000, "PDF 应包含完整版式内容");
        assertEquals("%PDF-", new String(pdf, 0, 5, "ASCII"));
        try (PDDocument doc = PDDocument.load(pdf))
        {
            assertEquals(1, doc.getNumberOfPages());
            String text = new PDFTextStripper().getText(doc);
            // 标题带字距，文本提取会在字间插空格；断言前去掉空白
            String compact = text.replaceAll("\\s", "")
                    .replaceAll("[\\u2010-\\u2015\\u2212]", "-");
            assertTrue(compact.contains("作品著作权登记证书"), text);
            assertTrue(compact.contains("雨夜归人"), text);
            assertTrue(compact.contains("林澈"), text);
            assertTrue(compact.contains("BQ20261210-0042"), text);
            assertTrue(compact.contains("0xabcdef0123456789abcdef0123456789abcdef01"), text);
        }
    }

    @Test
    void htmlEscapesCertificateFields() throws Exception
    {
        SysCopyrightCert cert = sampleCert();
        cert.setWorkName("<script>alert(1)</script>");
        String html = CertificatePdfRenderer.buildHtml(cert);
        assertTrue(!html.contains("<script>alert"), html);
        assertTrue(html.contains("&lt;script&gt;"), html);
    }
}
