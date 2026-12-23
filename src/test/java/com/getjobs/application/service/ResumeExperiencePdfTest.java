package com.getjobs.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class ResumeExperiencePdfTest {
    private final ResumeExperienceWorkflow workflow = new ResumeExperienceWorkflow("");

    @Test void preservesResumeContentAndKeepsAuditNotesOutOfThePdf() {
        String content = workflow.pdfContent("""
                ```markdown
                # 林澄（虚构样例）
                求职意向：AI 产品经理

                ## 项目经历
                ### 客服原型
                *虚构测试项目*
                - **需求梳理**：整理场景，保留定义。

                ## 教育经历
                东湾应用大学｜信息管理本科

                ## 核验底稿
                | 核验项 | 待补证据 |
                ```
                """);
        assertTrue(content.startsWith("林澄（虚构样例）"));
        assertTrue(content.indexOf("教育经历") < content.indexOf("项目经历"));
        assertTrue(content.contains("- 需求梳理：整理场景，保留定义。"));
        assertFalse(content.contains("核验底稿"));
        assertFalse(content.contains("*"));
        assertFalse(content.contains("```"));
        assertTrue(ResumePdfService.html("样例", content, new ResumePdfService.Layout("reference-01", 10.5, 1.6), true)
                .contains("<strong>需求梳理</strong>"));
    }

    @Test void refusesAnEmptyResume() {
        assertThrows(ResponseStatusException.class, () -> workflow.pdfContent("## 核验底稿\n还没有简历内容。"));
    }
}
