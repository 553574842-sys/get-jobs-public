package com.getjobs.application.service;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ResumeReferenceAnalysisTest {
    private final ResumeReferenceAnalysis analysis = new ResumeReferenceAnalysis();

    @Test void readsPdfHeadingAndBodyStylesFromOriginalCommands() throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var document = new PDDocument()) {
            var page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            try (var stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 15.5f);
                stream.setNonStrokingColor(new Color(34, 68, 102));
                stream.newLineAtOffset(48, 750);
                stream.showText("EXPERIENCE");
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
                stream.setNonStrokingColor(Color.BLACK);
                stream.newLineAtOffset(0, -24);
                stream.showText("Reviewed support requests.");
                stream.endText();
            }
            document.save(bytes);
        }
        var report = analysis.inspect(upload("reference.pdf", bytes), false);
        assertEquals("PDF", report.format());
        assertTrue(report.facts().getFirst().contains("210 × 297"));
        assertTrue(report.previews().getFirst().startsWith("data:image/jpeg;base64,"));
        var experience = report.sections().getFirst();
        assertEquals("EXPERIENCE", experience.name());
        assertEquals(new ResumeReferenceAnalysis.Style("Helvetica-Bold", 15.5, "#224466"), experience.headingStyles().getFirst());
        assertEquals(new ResumeReferenceAnalysis.Style("Helvetica", 10.0, "#000000"), experience.bodyStyles().getFirst());
        assertEquals("Reviewed support requests.", experience.excerpt());
        assertNull(report.review());
    }

    @Test void readsDeclaredWordStyleWithExplicitHeadingAndInheritedBodyDefaults() throws Exception {
        String namespace = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"";
        String document = """
                <w:document %s><w:body>
                <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Selected work</w:t></w:r></w:p>
                <w:p><w:r><w:t>Designed an intake form.</w:t></w:r></w:p>
                <w:sectPr><w:cols w:num="2"/></w:sectPr>
                </w:body></w:document>
                """.formatted(namespace);
        String styles = """
                <w:styles %s>
                <w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Arial"/><w:sz w:val="22"/></w:rPr></w:rPrDefault></w:docDefaults>
                <w:style w:type="paragraph" w:styleId="Heading1"><w:rPr><w:sz w:val="32"/><w:color w:val="224466"/></w:rPr></w:style>
                </w:styles>
                """.formatted(namespace);
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var part : Map.of("word/document.xml", document, "word/styles.xml", styles).entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        var report = analysis.inspect(upload("reference.docx", bytes), false);
        assertTrue(report.previews().isEmpty());
        assertTrue(report.facts().stream().anyMatch(fact -> fact.contains("2 栏")));
        var section = report.sections().getFirst();
        assertEquals("Selected work", section.name());
        assertEquals(new ResumeReferenceAnalysis.Style("Arial", 16.0, "#224466"), section.headingStyles().getFirst());
        assertEquals(new ResumeReferenceAnalysis.Style("Arial", 11.0, null), section.bodyStyles().getFirst());
    }

    @Test void returnsRasterDimensionsWithoutClaimingExactTypography() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(70, 100, BufferedImage.TYPE_INT_RGB), "png", bytes);
        var report = analysis.inspect(upload("reference.png", bytes), false);
        assertEquals("PNG", report.format());
        assertTrue(report.facts().getFirst().contains("70 × 100"));
        assertEquals(1, report.previews().size());
        assertFalse(report.palette().isEmpty());
        assertTrue(report.sections().isEmpty());
        assertThrows(ResponseStatusException.class, () -> analysis.inspect(upload("fake.pdf", bytes), false));
    }

    private static MockMultipartFile upload(String name, ByteArrayOutputStream bytes) {
        return new MockMultipartFile("file", name, null, bytes.toByteArray());
    }
}
