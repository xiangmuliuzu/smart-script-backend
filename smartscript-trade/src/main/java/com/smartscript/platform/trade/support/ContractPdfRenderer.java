package com.smartscript.platform.trade.support;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import org.apache.fontbox.FontBoxFont;
import org.apache.fontbox.ttf.OS2WindowsMetricsTable;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.CIDSystemInfo;
import org.apache.pdfbox.pdmodel.font.FontCache;
import org.apache.pdfbox.pdmodel.font.FontFormat;
import org.apache.pdfbox.pdmodel.font.FontInfo;
import org.apache.pdfbox.pdmodel.font.FontMapper;
import org.apache.pdfbox.pdmodel.font.FontMappers;
import org.apache.pdfbox.pdmodel.font.FontProvider;
import org.apache.pdfbox.pdmodel.font.PDPanoseClassification;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.util.Matrix;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * 合同 PDF 统一渲染器（openhtmltopdf）。
 * <p>
 * APP 端（TradeContractService）与管理端（ContractManageController）共用，
 * 中文字体定位顺序：系统属性 smartscript.contract.pdf.font
 * → classpath fonts/contract-cjk.ttf（随包字体：Noto Sans SC Regular 静态实例，SIL OFL 1.1，
 * 见同目录 NOTO_SANS_SC_LICENSE.txt；jar 内资源会释放到临时目录后加载）
 * → Windows 等线 → Linux 常见中文字体。定位结果进程内缓存。
 * <p>
 * 上传件逐页渲染走 PDFBox：未嵌入字体的 CJK PDF（如 STSong-Light/UniGB-UCS2-H）须经
 * PDFBox FontMapper 替换字体，替换候选来自系统字体扫描且要求 OS/2 简体中文代码页位——
 * 部署机缺字体或该位缺失时全页中文变 .notdef 方块。故渲染前把定位到的中文字体
 * 注册进 PDFBox（见 {@link #ensurePdfBoxChineseFont()}），不再依赖系统扫描结果。
 */
@Component
public class ContractPdfRenderer
{
    private static final Logger log = LoggerFactory.getLogger(ContractPdfRenderer.class);

    private static final String CLASSPATH_FONT = "/fonts/contract-cjk.ttf";

    private volatile Path cachedFont;

    private volatile boolean resolved;

    private volatile boolean pdfBoxFontRegistered;

    /**
     * 渲染 HTML 为 PDF 字节流。
     *
     * @param html 合同完整 HTML（图片路径需已通过 ContractHtmlSupport.resolveProfileImages 处理）
     */
    public byte[] render(String html) throws IOException
    {
        PdfRendererBuilder builder = new PdfRendererBuilder();
        builder.useFastMode();
        Path font = resolveChineseFont();
        if (font != null)
        {
            builder.useFont(font.toFile(), "ContractCjk");
        }
        builder.withHtmlContent(html, null);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        builder.toStream(output);
        builder.run();
        return output.toByteArray();
    }

    /**
     * 上传件签章落位描述：一枚签名或印章图片在某一页的摆放。
     * 坐标以页面比例(0..1)给出，x/y 为浮块左上角（y 自页面顶部向下），w 为宽度比例，
     * 高度按图片自身宽高比推算，落章时换算为页面 points。
     * rotation 为绕浮块中心的旋转角度（度，顺时针为正，与前端 CSS rotate 同向）。
     */
    public static final class Stamp
    {
        public final byte[] image;
        public final int page;
        public final double xFrac;
        public final double yFrac;
        public final double wFrac;
        public final double rotation;
        public final String kind;

        public Stamp(byte[] image, int page, double xFrac, double yFrac, double wFrac, double rotation, String kind)
        {
            this.image = image;
            this.page = page;
            this.xFrac = xFrac;
            this.yFrac = yFrac;
            this.wFrac = wFrac;
            this.rotation = rotation;
            this.kind = kind;
        }
    }

    /** 上传 PDF 页数（用于逐页渲染与前端翻页）；解析失败抛 IOException。 */
    public int countPages(byte[] pdf) throws IOException
    {
        try (PDDocument doc = PDDocument.load(pdf))
        {
            return doc.getNumberOfPages();
        }
    }

    /**
     * 将上传 PDF 的第 pageIndex（0 基）页渲染为 PNG 字节，供前端展示与拖拽定位。
     *
     * @param dpi 渲染分辨率，建议 100~150，越大越清晰但图片越大
     */
    public byte[] renderPageToPng(byte[] pdf, int pageIndex, float dpi) throws IOException
    {
        ensurePdfBoxChineseFont();
        try (PDDocument doc = PDDocument.load(pdf))
        {
            if (pageIndex < 0 || pageIndex >= doc.getNumberOfPages())
            {
                throw new IOException("PDF 页码越界: " + pageIndex + "/" + doc.getNumberOfPages());
            }
            PDFRenderer renderer = new PDFRenderer(doc);
            BufferedImage image = renderer.renderImageWithDPI(pageIndex, dpi);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        }
    }

    /**
     * 一次性把整个 PDF 逐页渲染为 PNG 字节列表（索引即页号，0 基）。
     * <p>仅 {@code PDDocument.load} 一次并复用同一 {@link PDFRenderer}，避免逐页调用 {@code renderPageToPng}
     * 导致的 O(页数²) 全量解析开销。渲染过程中每页 BufferedImage 用完即可被 GC，堆占用不随页数线性堆积。
     */
    public List<byte[]> renderAllPagesToPng(byte[] pdf, float dpi) throws IOException
    {
        ensurePdfBoxChineseFont();
        try (PDDocument doc = PDDocument.load(pdf))
        {
            int pageCount = doc.getNumberOfPages();
            PDFRenderer renderer = new PDFRenderer(doc);
            List<byte[]> pages = new ArrayList<>(pageCount);
            for (int i = 0; i < pageCount; i++)
            {
                BufferedImage image = renderer.renderImageWithDPI(i, dpi);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ImageIO.write(image, "png", out);
                pages.add(out.toByteArray());
            }
            return pages;
        }
    }

    /**
     * 在上传 PDF 上按坐标盖章：把每枚签名/印章图片绘制到指定页指定位置，输出新 PDF 字节。
     * <p>坐标换算基于页面 CropBox（多数合同 CropBox==MediaBox 且原点为 0，此时精确）；
     * PDF 用户空间原点在左下角，故 y 需自顶部翻转为自底部。页面 /Rotate≠0 暂不特殊处理。
     */
    public byte[] stampImages(byte[] pdf, List<Stamp> stamps) throws IOException
    {
        try (PDDocument doc = PDDocument.load(pdf))
        {
            int pageCount = doc.getNumberOfPages();
            for (Stamp stamp : stamps)
            {
                if (stamp.image == null || stamp.image.length == 0)
                {
                    continue;
                }
                if (stamp.page < 0 || stamp.page >= pageCount)
                {
                    log.warn("签章页码越界，已跳过: kind={} page={}/{}", stamp.kind, stamp.page, pageCount);
                    continue;
                }
                PDPage page = doc.getPage(stamp.page);
                PDImageXObject xobj = PDImageXObject.createFromByteArray(doc, stamp.image, stamp.kind);
                PDRectangle box = page.getCropBox() != null ? page.getCropBox() : page.getMediaBox();
                float llx = box.getLowerLeftX();
                float lly = box.getLowerLeftY();
                float boxW = box.getWidth();
                float boxH = box.getHeight();
                float drawW = (float) (stamp.wFrac * boxW);
                float drawH = drawW * ((float) xobj.getHeight() / (float) Math.max(1, xobj.getWidth()));
                float drawX = llx + (float) stamp.xFrac * boxW;
                float topY = lly + (1f - (float) stamp.yFrac) * boxH;
                float drawY = topY - drawH;
                try (PDPageContentStream cs = new PDPageContentStream(doc, page,
                        PDPageContentStream.AppendMode.APPEND, true, true))
                {
                    if (stamp.rotation == 0)
                    {
                        cs.drawImage(xobj, drawX, drawY, drawW, drawH);
                        continue;
                    }
                    // 单位方块先缩放、再绕自身中心旋转、最后平移到浮块中心；
                    // PDF 用户空间 y 轴向上，顺时针角度取负才与前端预览同向。
                    AffineTransform at = new AffineTransform();
                    at.translate(drawX + drawW / 2f, drawY + drawH / 2f);
                    at.rotate(Math.toRadians(-stamp.rotation));
                    at.scale(drawW, drawH);
                    at.translate(-0.5, -0.5);
                    cs.drawImage(xobj, new Matrix(at));
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }

    /**
     * 把定位到的中文字体注册进 PDFBox FontMapper（进程内仅一次），供上传 PDF 逐页渲染替换未嵌入的 CJK 字体。
     * <p>
     * PDFBox 按名直查不到时按 CIDSystemInfo 字符集匹配候选字体，要求候选 OS/2 ulCodePageRange
     * 含简体中文位——Linux 常见 WQY 等字体该位常缺失，系统扫描得到也会被过滤掉而全页方块。
     * 本注册用复合 FontProvider 把本字体并入候选表，并强制置该位；同时给常见 Adobe/系统 CJK
     * PostScript 名登记字重映射，使按名查找也能命中。FontMapperImpl 为包私有类，
     * getProvider/setProvider/getFontCache/addSubstitute 经反射调用（公开方法、单次注册）。
     * 注册失败只记 warn 不阻断渲染：已嵌入字体的 PDF 不受影响，未嵌入的退回系统扫描兜底。
     */
    void ensurePdfBoxChineseFont()
    {
        if (pdfBoxFontRegistered)
        {
            return;
        }
        synchronized (this)
        {
            if (pdfBoxFontRegistered)
            {
                return;
            }
            pdfBoxFontRegistered = true;
            try
            {
                Path fontPath = resolveChineseFont();
                if (fontPath == null)
                {
                    log.warn("未注册 PDFBox 中文字体：无可用中文字体文件，未嵌入字体的上传 PDF 中文可能变方块");
                    return;
                }
                TrueTypeFont ttf = new TTFParser(false, true).parse(fontPath.toFile());
                RegisteredFontInfo info = new RegisteredFontInfo(ttf);

                FontMapper mapper = FontMappers.instance();
                Class<?> implClass = mapper.getClass();
                java.lang.reflect.Method getProvider = implClass.getMethod("getProvider");
                getProvider.setAccessible(true);
                FontProvider original = (FontProvider) getProvider.invoke(mapper);
                java.lang.reflect.Method getFontCache = implClass.getMethod("getFontCache");
                getFontCache.setAccessible(true);
                ((FontCache) getFontCache.invoke(mapper)).addFont(info, ttf);

                FontProvider composite = new FontProvider()
                {
                    @Override
                    public String toDebugString()
                    {
                        return original.toDebugString() + "+contractCjk(" + info.getPostScriptName() + ")";
                    }

                    @Override
                    public List<? extends FontInfo> getFontInfo()
                    {
                        List<FontInfo> all = new ArrayList<>(original.getFontInfo());
                        all.add(info);
                        return all;
                    }
                };
                java.lang.reflect.Method setProvider =
                        implClass.getMethod("setProvider", FontProvider.class);
                setProvider.setAccessible(true);
                setProvider.invoke(mapper, composite);

                java.lang.reflect.Method addSubstitute =
                        implClass.getMethod("addSubstitute", String.class, String.class);
                addSubstitute.setAccessible(true);
                for (String alias : new String[] {"STSong-Light", "STSong", "SimSun", "SimHei",
                        "MicrosoftYaHei", "DengXian", "FangSong", "KaiTi"})
                {
                    addSubstitute.invoke(mapper, alias, info.getPostScriptName());
                }
                log.info("已注册中文字体到 PDFBox 渲染: {} ({})", info.getPostScriptName(), fontPath);
            }
            catch (Exception e)
            {
                log.warn("注册中文字体到 PDFBox 失败，未嵌入字体的上传 PDF 中文可能变方块: {}", e.getMessage());
            }
        }
    }

    /** 本方注册字体的 FontInfo：元数据取自字体 OS/2 表，代码页强制含简体中文位（见 ensurePdfBoxChineseFont）。 */
    private static final class RegisteredFontInfo extends FontInfo
    {
        /** OS/2 ulCodePageRange1 简体中文（GB2312）位，PDFBox CID 字符集匹配的硬性条件。 */
        private static final int CHINESE_SIMPLIFIED_BIT = 1 << 18;

        private final TrueTypeFont font;
        private final String postScriptName;
        private final int familyClass;
        private final int weightClass;
        private final int codePageRange1;
        private final int codePageRange2;
        private final int macStyle;
        private final PDPanoseClassification panose;

        RegisteredFontInfo(TrueTypeFont font) throws IOException
        {
            this.font = font;
            String name = font.getName();
            if ((name == null || name.isBlank()) && font.getNaming() != null)
            {
                name = font.getNaming().getPostScriptName();
            }
            this.postScriptName = (name == null || name.isBlank()) ? "ContractCjk" : name;

            int family = -1;
            int weight = -1;
            long range1 = 0;
            long range2 = 0;
            byte[] panoseBytes = null;
            OS2WindowsMetricsTable os2 = font.getOS2Windows();
            if (os2 != null)
            {
                family = os2.getFamilyClass();
                weight = os2.getWeightClass();
                range1 = os2.getCodePageRange1();
                range2 = os2.getCodePageRange2();
                panoseBytes = os2.getPanose();
            }
            this.familyClass = family;
            this.weightClass = weight;
            this.codePageRange1 = (int) range1 | CHINESE_SIMPLIFIED_BIT;
            this.codePageRange2 = (int) range2;
            this.macStyle = font.getHeader() != null ? font.getHeader().getMacStyle() : 0;
            this.panose = panoseBytes != null && panoseBytes.length == 10
                    ? new PDPanoseClassification(panoseBytes) : null;
        }

        @Override
        public String getPostScriptName()
        {
            return postScriptName;
        }

        @Override
        public FontFormat getFormat()
        {
            return FontFormat.TTF;
        }

        @Override
        public CIDSystemInfo getCIDSystemInfo()
        {
            return null;
        }

        @Override
        public FontBoxFont getFont()
        {
            return font;
        }

        @Override
        public int getFamilyClass()
        {
            return familyClass;
        }

        @Override
        public int getWeightClass()
        {
            return weightClass;
        }

        @Override
        public int getCodePageRange1()
        {
            return codePageRange1;
        }

        @Override
        public int getCodePageRange2()
        {
            return codePageRange2;
        }

        @Override
        public int getMacStyle()
        {
            return macStyle;
        }

        @Override
        public PDPanoseClassification getPanose()
        {
            return panose;
        }
    }

    /** 中文字体定位（进程内缓存）。找不到返回 null，由 openhtmltopdf 使用内置兜底字体。 */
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
                log.info("合同 PDF 中文字体: {}", cachedFont);
            }
            else
            {
                log.warn("未找到合同 PDF 中文字体，中文内容可能无法正确渲染。"
                        + "可通过系统属性 smartscript.contract.pdf.font 或 classpath fonts/contract-cjk.ttf 指定");
            }
        }
        return cachedFont;
    }

    private Path findChineseFont() throws IOException
    {
        String configured = System.getProperty("smartscript.contract.pdf.font");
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

    /** 将 classpath 打包字体释放到临时目录（jar 内资源无法直接以文件形式交给 openhtmltopdf）。 */
    private Path extractClasspathFont() throws IOException
    {
        try (InputStream in = ContractPdfRenderer.class.getResourceAsStream(CLASSPATH_FONT))
        {
            if (in == null)
            {
                return null;
            }
            Path target = Files.createTempFile("contract-cjk", ".ttf");
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            target.toFile().deleteOnExit();
            return target;
        }
    }
}
