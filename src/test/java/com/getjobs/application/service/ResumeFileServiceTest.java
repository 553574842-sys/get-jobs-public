package com.getjobs.application.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ResumeFileServiceTest {
    final ResumeFileService files = new ResumeFileService();

    @Test void importsTextWithoutChangingSpacingOrLineEndings() {
        String original = "张三\r\n\r\n  已确认的  项目描述。\n";
        assertEquals(original, files.extract(new MockMultipartFile("file", "简历.txt", "text/plain", original.getBytes(StandardCharsets.UTF_8))));
        assertThrows(ResponseStatusException.class, () -> files.extract(new MockMultipartFile("file", "简历.doc", "application/msword", new byte[]{1})));
        assertThrows(ResponseStatusException.class, () -> files.extract(new MockMultipartFile("file", "简历.txt", "text/plain", new byte[]{(byte) 0xff})));
    }

    @Test void importsDocxParagraphsAndRejectsExternalEntitiesAndZipBombs() throws Exception {
        String xml = "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>张三</w:t></w:r></w:p><w:p><w:r><w:t xml:space=\"preserve\">  项目经历</w:t></w:r></w:p></w:body></w:document>";
        assertEquals("张三\n  项目经历\n", files.extract(docx(xml)));
        assertThrows(ResponseStatusException.class, () -> files.extract(docx("<!DOCTYPE document [<!ENTITY xxe SYSTEM \"file:///not-readable\">]>" + xml)));
        assertThrows(ResponseStatusException.class, () -> files.extract(docx("x".repeat(2 * 1024 * 1024 + 1))));
    }

    @Test void escapesUntrustedTextInPdfHtml() {
        String html = ResumePdfService.html("<script>bad</script>", "张三\n项目经历\n<script>bad</script> & <img src='https://example.com'>");
        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;"));
        assertTrue(html.contains("<h2 class=experience-section-title>项目经历</h2>"));
        assertTrue(html.contains("default-src 'none'"));
    }

    @Test void importsTableCellsAndSpecialCharactersWithAnExplicitLayoutWarning() throws Exception {
        String xml = """
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:tbl>
                <w:tr><w:tc><w:p><w:r><w:t>岗位</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>数据分析师 C++ / SQL</w:t></w:r></w:p></w:tc></w:tr>
                <w:tr><w:tc><w:p><w:r><w:t>成果</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>正确率 99.5% &amp; 覆盖（测试）</w:t></w:r></w:p></w:tc></w:tr>
                </w:tbl></w:body></w:document>
                """;
        var imported = files.inspect(docx(xml));
        assertEquals("岗位\n数据分析师 C++ / SQL\n成果\n正确率 99.5% & 覆盖（测试）\n", imported.content());
        assertTrue(imported.warnings().getFirst().contains("表格"));
    }

    @Test void keepsTextFromBothPdfColumnsAndWarnsAboutReadingOrder() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(); document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText(); stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                stream.newLineAtOffset(40, 700); stream.showText("Skills: SQL C++");
                stream.newLineAtOffset(250, 0); stream.showText("Experience: Analyst");
                stream.newLineAtOffset(-250, -25); stream.showText("Education: University");
                stream.newLineAtOffset(250, 0); stream.showText("Built 10 reports; accuracy 99.5%"); stream.endText();
            }
            document.save(bytes);
        }
        var imported = files.inspect(new MockMultipartFile("file", "two-columns.pdf", "application/pdf", bytes.toByteArray()));
        for (String marker : new String[]{"SQL C++", "Analyst", "University", "99.5%"}) assertTrue(imported.content().contains(marker));
        assertTrue(imported.warnings().getFirst().contains("双栏"));
    }

    @Test void rejectsImageOnlyAndExcessivelyLongPdfInsteadOfInventingContent() throws Exception {
        for (int pages : new int[]{1, 21}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (PDDocument document = new PDDocument()) {
                for (int i = 0; i < pages; i++) document.addPage(new PDPage());
                document.save(bytes);
            }
            assertThrows(ResponseStatusException.class, () -> files.extract(new MockMultipartFile("file", "empty.pdf", "application/pdf", bytes.toByteArray())));
        }
    }

    @Test void boundsPreviewImagesWhileReportingTheCompletePdfPageCount() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PDDocument document = new PDDocument()) {
            for (int i = 0; i < 9; i++) document.addPage(new PDPage());
            document.save(bytes);
        }
        var preview = new ResumePdfService().previewBytes(bytes.toByteArray());
        assertEquals(9, preview.totalPages());
        assertEquals(8, preview.images().size());
        assertTrue(preview.truncated());
        assertTrue(preview.images().getFirst().startsWith("data:image/png;base64,"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "GETJOBS_TEST_PDF", matches = "1")
    void paginatesLongChineseResumeWithoutLosingTheLastLineOrSpecialCharacters() throws Exception {
        StringBuilder content = new StringBuilder("测试候选人\n项目经历\n");
        for (int i = 1; i <= 150; i++) content.append("第 ").append(i).append(" 项：使用 C++ / C# / SQL 处理报表，正确率 99.5% & 覆盖（测试）。\n");
        content.append("最后一行：全部经历结束。");
        ResumePdfService pdf = new ResumePdfService();
        byte[] bytes = pdf.render("长简历回归", content.toString());
        assertTrue(pdf.pageCount(bytes) > 1);
        try (var document = Loader.loadPDF(bytes)) {
            String text = new PDFTextStripper().getText(document);
            assertTrue(text.contains("C++ / C# / SQL"));
            assertTrue(text.contains("99.5% &"));
            assertTrue(text.contains("最后一行：全部经历结束。"));
        }
        Files.write(Path.of("build", "resume-long-verification.pdf"), bytes);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "GETJOBS_TEST_PDF", matches = "1")
    void exportsAndReimportsRealSelectableChinesePdf() throws Exception {
        byte[] bytes = new ResumePdfService().render("验证简历", "张三\n数据分析师\n项目经历\n负责处理 10 份报表。\n已确认内容原样保留。");
        try (var document = Loader.loadPDF(bytes)) {
            assertEquals(1, document.getNumberOfPages());
            String text = new PDFTextStripper().getText(document);
            assertTrue(text.contains("张三"));
            assertTrue(text.contains("10 份报表"));
            assertTrue(text.contains("已确认内容原样保留"));
            javax.imageio.ImageIO.write(new org.apache.pdfbox.rendering.PDFRenderer(document).renderImageWithDPI(0, 100),
                    "png", Path.of("build", "resume-pdf-preview.png").toFile());
        }
        assertTrue(files.extract(new MockMultipartFile("file", "验证.pdf", "application/pdf", bytes)).contains("张三"));
        Path output = Path.of("build", "resume-verification.pdf");
        Files.createDirectories(output.getParent());
        Files.write(output, bytes);
    }

    private MockMultipartFile docx(String xml) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return new MockMultipartFile("file", "简历.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", bytes.toByteArray());
    }
}
