package com.getjobs.application.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "GETJOBS_BROWSER_TEST", matches = "1")
class ResumeImageTemplatesRenderTest {
    @Test void exportsFiveSelectableA4SamplesAndPreservesLongDocuments() throws Exception {
        Path output = Path.of(System.getenv().getOrDefault("GETJOBS_TEMPLATE_OUTPUT", "build/image-template-samples"));
        Files.createDirectories(output);
        var lines = new ObjectMapper().readValue(Files.readString(Path.of("front/app/resume/resume-image-style-sample.json")), new TypeReference<List<String>>() {});
        String content = String.join("\n", lines);
        var avatar = new BufferedImage(240, 320, BufferedImage.TYPE_INT_RGB);
        var g = avatar.createGraphics();
        g.setColor(new Color(240, 243, 247)); g.fillRect(0, 0, 240, 320);
        g.setColor(new Color(164, 177, 194)); g.fillOval(70, 45, 100, 110); g.fillRoundRect(35, 170, 170, 180, 90, 90);
        g.dispose();
        var image = new ByteArrayOutputStream(); ImageIO.write(avatar, "png", image);
        String photo = "data:image/png;base64," + Base64.getEncoder().encodeToString(image.toByteArray());
        Files.write(output.resolve("sample-photo.png"), image.toByteArray());
        var service = new ResumePdfService();
        for (int n = 36; n <= 40; n++) {
            String id = "reference-" + n;
            var layout = new ResumePdfService.Layout(id, 10.5, 1.5, photo);
            byte[] pdf = service.render("模板演示（非个人经历）", content, layout);
            Files.write(output.resolve(id + ".pdf"), pdf);
            Files.writeString(output.resolve(id + ".html"), ResumePdfService.html("模板演示", content, layout));
            try (var document = Loader.loadPDF(pdf)) {
                assertEquals(1, document.getNumberOfPages(), id + " sample should fit A4");
                String extracted = new PDFTextStripper().getText(document).replaceAll("\\s+", "");
                for (String required : List.of("示例候选人", "示例大学", "示例科技团队", "知识库问答助手", "求职材料工作台", "校园产品交流社", "专业技能", "sample@example.test")) {
                    assertTrue(extracted.contains(required), id + " missing " + required);
                }
                var page = document.getPage(0).getMediaBox();
                assertEquals(595.28, page.getWidth(), 1);
                assertEquals(841.89, page.getHeight(), 1);
                ImageIO.write(new PDFRenderer(document).renderImageWithDPI(0, 120), "png", output.resolve(id + ".png").toFile());
            }
        }
        String longContent = content + ("\n## 补充项目\n### 内容保留验证 | 个人练习 | 2025.01-2025.12\n"
                + "• 边界检查：这段材料需要在长内容中完整保留，禁止缩减或遮住正文。\n").repeat(14) + "\n最终核验文字";
        for (String id : List.of("reference-36", "reference-37", "reference-40")) {
            byte[] pdf = service.render("长内容分页", longContent, new ResumePdfService.Layout(id, 10.5, 1.5));
            Files.write(output.resolve(id + "-long.pdf"), pdf);
            try (var document = Loader.loadPDF(pdf)) {
                assertTrue(document.getNumberOfPages() > 1);
                assertTrue(new PDFTextStripper().getText(document).replaceAll("\\s+", "").contains("最终核验文字"));
            }
        }
    }
}
