package com.smartscript.platform.trade.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.CIDFontMapping;
import org.apache.pdfbox.pdmodel.font.FontInfo;
import org.apache.pdfbox.pdmodel.font.FontMapper;
import org.apache.pdfbox.pdmodel.font.FontMappers;
import org.apache.pdfbox.pdmodel.font.PDCIDSystemInfo;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;

/**
 * 上传件 PDFBox 中文渲染回归：随包中文字体注册后，未嵌入字体的 CJK Type0 字体
 * （如 STSong-Light / UniGB-UCS2-H，样例见服务合同样例 PDF）必须能解析到随包字体，
 * 否则部署机无系统 CJK 字体/码位不匹配时逐页图片全页中文方块。
 */
class ContractPdfRendererCjkTest
{
    private static final int CHINESE_SIMPLIFIED_BIT = 1 << 18;

    @Test
    void bundledFontIsRegisteredWithSimplifiedChineseCharset() throws Exception
    {
        new ContractPdfRenderer().ensurePdfBoxChineseFont();

        FontMapper mapper = FontMappers.instance();
        Method getProvider = mapper.getClass().getMethod("getProvider");
        getProvider.setAccessible(true);
        org.apache.pdfbox.pdmodel.font.FontProvider provider =
                (org.apache.pdfbox.pdmodel.font.FontProvider) getProvider.invoke(mapper);

        FontInfo bundled = null;
        for (FontInfo info : provider.getFontInfo())
        {
            if (info.getPostScriptName() != null && info.getPostScriptName().startsWith("NotoSansSC"))
            {
                bundled = info;
                break;
            }
        }
        assertNotNull(bundled, "随包字体应出现在 PDFBox FontProvider 候选列表");
        assertTrue((bundled.getCodePageRange1() & CHINESE_SIMPLIFIED_BIT) != 0,
                "注册字体代码页须含简体中文位，否则 CID 字符集匹配会过滤掉");
    }

    @Test
    void stSongLightResolvesToBundledFont() throws Exception
    {
        new ContractPdfRenderer().ensurePdfBoxChineseFont();

        COSDictionary dict = new COSDictionary();
        dict.setItem(COSName.REGISTRY, new COSString("Adobe"));
        dict.setItem(COSName.ORDERING, new COSString("GB1"));
        java.lang.reflect.Constructor<PDCIDSystemInfo> ctor =
                PDCIDSystemInfo.class.getDeclaredConstructor(COSDictionary.class);
        ctor.setAccessible(true);
        PDCIDSystemInfo gb1 = ctor.newInstance(dict);

        CIDFontMapping mapping = FontMappers.instance().getCIDFont(
                "STSong-Light", new PDFontDescriptor(new COSDictionary()), gb1);

        assertNotNull(mapping.getTrueTypeFont());
        assertTrue(mapping.getTrueTypeFont() instanceof TrueTypeFont);
        String psName = ((TrueTypeFont) mapping.getTrueTypeFont()).getName();
        assertTrue(psName != null && psName.startsWith("NotoSansSC"),
                "STSong-Light 应替换为随包 NotoSansSC，实际: " + psName);
    }

    @Test
    void rendersNonEmbeddedCjkType0PdfPage() throws Exception
    {
        byte[] pdf = buildNonEmbeddedCjkPdf();

        List<byte[]> pages = new ContractPdfRenderer().renderAllPagesToPng(pdf, 72f);

        assertEquals(1, pages.size());
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(pages.get(0)));
        assertNotNull(image);
        assertTrue(image.getWidth() > 0 && image.getHeight() > 0);
    }

    /** 构造一个未嵌入字体的 Type0 中文 PDF（与上传样例同形态：引用字体但不嵌入）。 */
    private byte[] buildNonEmbeddedCjkPdf() throws Exception
    {
        try (PDDocument doc = new PDDocument();
             InputStream in = getClass().getResourceAsStream("/fonts/contract-cjk.ttf"))
        {
            assertNotNull(in, "随包字体应在 classpath /fonts/contract-cjk.ttf");
            PDType0Font font = PDType0Font.load(doc, in, false);
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(doc, page))
            {
                stream.beginText();
                stream.setFont(font, 24);
                stream.newLineAtOffset(72, 700);
                stream.showText("服务合同中文测试");
                stream.endText();
                // 页面资源须引用该字体（load 已登记进文档资源则 showText 可直接编码）
                page.getResources().put(COSName.getPDFName("CjkFont"), font);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }
}
