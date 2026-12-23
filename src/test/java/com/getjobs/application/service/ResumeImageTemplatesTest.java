package com.getjobs.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ResumeImageTemplatesTest {
    static String photo() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(24, 32, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    @Test void fiveImageStylesKeepSourceFactsAndUseAlignedEducationAndWorkFields() throws Exception {
        String content = "候选人\n产品经理 | 邮箱：sample@example.test\n教育经历\n示例大学 | 本科 | 2020.09-2024.06\n"
                + "实习经历\n### 示例公司 | 产品实习生 | 2024.06-2024.09\n• 需求梳理：保持已确认原文  两个空格。\n校园经历\n社团组织者\n专业技能\nSQL";
        for (String id : List.of("reference-36", "reference-37", "reference-38", "reference-39", "reference-40")) {
            String html = ResumePdfService.html("示例", content, new ResumePdfService.Layout(id, 10.5, 1.6, photo()));
            assertTrue(html.contains("image-template " + id));
            assertTrue(html.contains("<img class=resume-photo alt=\"证件照\" src=\"data:image/png;base64,"));
            assertTrue(html.contains("class=entry-org>示例大学</span>"));
            assertTrue(html.contains("class=entry-role>产品实习生</span>"));
            assertTrue(html.contains("class=entry-date>2024.06-2024.09</span>"));
            assertTrue(html.contains("<strong>需求梳理</strong> 保持已确认原文  两个空格。"));
            assertTrue(html.indexOf(">教育经历<") < html.indexOf(">实习经历<"));
            assertTrue(html.contains(">校园经历<"));
            assertFalse(html.contains("大厂面试官"));
        }
    }

    @Test void photoIsOptionalAndOnlyBoundedRealRasterImagesAreAccepted() throws Exception {
        assertNull(new ResumePdfService.Layout("reference-36", 10.5, 1.6).photo());
        assertEquals(photo(), new ResumePdfService.Layout("reference-36", 10.5, 1.6, photo()).photo());
        assertThrows(ResponseStatusException.class, () -> new ResumePdfService.Layout("reference-36", 10.5, 1.6, "https://example.com/private.jpg"));
        assertThrows(ResponseStatusException.class, () -> new ResumePdfService.Layout("reference-36", 10.5, 1.6, "data:image/svg+xml;base64,PHN2Zz4="));
        assertThrows(ResponseStatusException.class, () -> new ResumePdfService.Layout("reference-36", 10.5, 1.6, "data:image/png;base64,bm90LWltYWdl"));
        assertFalse(ResumePdfService.html("示例", "候选人\n教育经历\n示例大学", new ResumePdfService.Layout("reference-36", 10.5, 1.6)).contains("<img"));
    }
}
