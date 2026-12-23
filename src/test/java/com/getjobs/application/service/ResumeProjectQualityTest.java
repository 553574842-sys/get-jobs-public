package com.getjobs.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class ResumeProjectQualityTest {
    private static final String POINTS = """
            - **需求洞察**：整理原始需求，需求覆盖率由 70% 提高到 90%。
            - **效果评估**：核对固定测试集，引用通过率由 65% 提高到 85%。
            - **迭代交付**：交付交互原型、验收清单和异常处理流程。
            """;
    private static final String ANALYTICS_POINTS = """
            - **指标建模**：整理合成商家台账，定义库存、内容和投放字段，模拟字段完整率由 75% 升至 95%（15/20→19/20）。
            - **交互验证**：搭建经营异常定位原型，组织 20 个合成任务的走查，模拟任务完成率由 60% 升至 85%（12/20→17/20）。
            - **迭代验收**：归类库存缺口、内容不足与广告授权三类问题，交付商家分层规则、需求优先级和验收清单。
            """;

    @Test void validThreeOrFourPointsAcceptMarkdownAndDoNotChangeTheSource() {
        String source = "候选人\r\n## 项目经历\r\n### 项目甲｜个人项目\r\n" + POINTS.replace("\n", "\r\n");
        assertTrue(ResumeProjectQuality.inspect(source).passed());
        assertDoesNotThrow(() -> ResumeProjectQuality.requireReady(source));
        assertTrue(ResumeProjectQuality.inspect(source + "- 部署验证：交付安装包。\r\n").passed());
        assertTrue(source.contains("**需求洞察**"));
        assertEquals(3, ResumeProjectQuality.inspect(source).projects().getFirst().bullets().size());
    }

    @Test void reportsAllDefectsInsteadOfSkippingTheOldOneLineProjects() {
        String source = "候选人\n个人项目\n项目甲\n" + POINTS + "\n更多产品实践 MORE PROJECTS\n05 项目乙\n• 设计原型并交付说明。\n教育经历 EDUCATION\n某大学";
        var report = ResumeProjectQuality.inspect(source);
        assertEquals(2, report.projects().size());
        assertFalse(report.passed());
        assertTrue(report.issues().stream().anyMatch(i -> i.project().equals("05 项目乙") && i.code().equals("POINT_COUNT")));
        assertTrue(report.issues().stream().anyMatch(i -> i.code().equals("LABEL")));
        assertTrue(report.issues().stream().anyMatch(i -> i.code().equals("PERCENT_COUNT")));
        var error = assertThrows(ResponseStatusException.class, () -> ResumeProjectQuality.requireReady(source));
        assertEquals(422, error.getStatusCode().value());
        assertTrue(error.getReason().contains("原材料已保留"));
    }

    @Test void recognizesImportedBilingualLayoutWithWrappedLinesAndMetadata() {
        String source = """
                候选人
                SELECTED WORK
                AI应用与产品实践 候选人 /个人项目
                以下均为个人项目，以产品设计与 AI辅助开发推进。
                01 项目甲 AI简历工作台 个人开发
                英国，伦敦 | 2025.06–2025.08
                • 需求洞察：整理需求，覆盖率达到 90%，保留
                原始记录与计算口径。
                • 效果评估：核对测试，引用通过率达到 85%。
                • 迭代交付：交付交互原型。
                02 项目乙 知识检索 本地应用
                • 需求洞察：梳理需求，覆盖率达到 80%。
                • 效果评估：核对答案，准确率达到 75%。
                • 迭代交付：交付安装包。
                更多产品实践 MORE PROJECTS
                03 项目丙 原型
                • 开发交互原型并验证异常。
                候选人 / 产品 2 / 02
                """;
        var report = ResumeProjectQuality.inspect(source);
        assertEquals(3, report.projects().size());
        assertEquals(3, report.projects().getFirst().bullets().size());
        assertEquals(2, report.projects().getFirst().percentagePoints());
        assertTrue(report.issues().stream().allMatch(i -> i.project().startsWith("03")));
    }

    @Test void rejectsFiveCharacterLabelsDuplicatesAndMoreThanFourPoints() {
        String source = "候选人\n项目经历\n项目甲\n" + POINTS.replace("需求洞察", "需求与流程")
                + "- 迭代交付：交付交互原型、验收清单和异常处理流程。\n- 部署验证：交付安装包。";
        var report = ResumeProjectQuality.inspect(source);
        for (String code : new String[]{"LABEL", "DUPLICATE_LABEL", "DUPLICATE_POINT", "POINT_COUNT"})
            assertTrue(report.issues().stream().anyMatch(i -> i.code().equals(code)), code);
    }

    @Test void rawCountsAndOneBulletContainingManyPercentagesCannotSatisfyTwoMetricPoints() {
        String source = "候选人\n项目经历\n项目甲\n" + POINTS.replace("引用通过率由 65% 提高到 85%", "核对 40 个问题并处理 12 个任务");
        assertEquals(1, ResumeProjectQuality.inspect(source).projects().getFirst().percentagePoints());
        assertThrows(ResponseStatusException.class, () -> ResumeProjectQuality.requireReady(source));
    }

    @Test void malformedProjectSectionsFailClosedWhileUnrelatedSectionsAreUnaffected() {
        assertFalse(ResumeProjectQuality.inspect("候选人\n项目经历\n\n教育经历\n某大学").passed());
        assertFalse(ResumeProjectQuality.inspect("候选人\n项目经历\n只有一个未分条的项目描述。").passed());
        assertTrue(ResumeProjectQuality.inspect("候选人\n工作经历\n已确认正文\n教育经历\n某大学").passed());
    }

    @Test void generatedExperiencesMustStillMeetTheProjectRequirements() {
        var renderer = new ResumePdfService();
        String source = "候选人\n项目经历\n项目甲\n• 交付原型。";
        assertEquals(422, assertThrows(ResponseStatusException.class, () -> renderer.renderExperience("测试", source)).getStatusCode().value());
    }

    @Test void labelsUseTheSameWeightAcrossMainAndMoreProjectsAndEveryTemplate() {
        String source = "候选人\n## 项目经历\n### 项目甲\n" + POINTS + "\n## 更多产品实践\n### 项目乙\n" + ANALYTICS_POINTS;
        for (var template : ResumeTemplates.all()) {
            String html = ResumePdfService.html("测试", source, new ResumePdfService.Layout(template.id(), 10.5, 1.6));
            assertTrue(html.contains("<strong>需求洞察</strong>"), template.id());
            assertTrue(html.contains("<strong>指标建模</strong>"), template.id());
            assertTrue(html.contains("<strong>效果评估</strong>"), template.id());
            var headings = java.util.regex.Pattern.compile("<h2 class=experience-section-title\\b[^>]*>(.*?)</h2>",
                    java.util.regex.Pattern.DOTALL).matcher(html);
            boolean found = false;
            while (headings.find()) {
                if (headings.group(1).replaceAll("<[^>]+>", "").equals("更多产品实践")) found = true;
            }
            assertTrue(found, template.id());
        }
    }

    @Test void rejectsCopiedProjectsEvenWhenTheirNamesAndLabelsDiffer() {
        String same = "合成测试\n## 项目经历\n### 项目甲\n" + POINTS + "\n### 项目乙\n" + POINTS;
        var report = ResumeProjectQuality.inspect(same);
        assertFalse(report.passed());
        assertTrue(report.issues().stream().anyMatch(i -> i.code().equals("DUPLICATE_PROJECT")));
        assertTrue(report.issues().stream().anyMatch(i -> i.code().equals("CROSS_PROJECT_DUPLICATE")));
        assertThrows(ResponseStatusException.class, () -> new ResumePdfService().renderExperience("重复测试", same));
        String relabeled = same.substring(0, same.indexOf("### 项目乙")) + "### 项目乙\n"
                + POINTS.replace("需求洞察", "业务梳理").replace("效果评估", "测试验收").replace("迭代交付", "原型设计");
        assertFalse(ResumeProjectQuality.inspect(relabeled).passed());
    }

    @Test void permitsASharedCapabilityLabelWhenProjectWorkIsDifferent() {
        String source = "合成测试\n## 项目经历\n### 项目甲\n" + POINTS + "\n### 项目乙\n"
                + ANALYTICS_POINTS.replace("指标建模", "需求洞察");
        assertTrue(ResumeProjectQuality.inspect(source).passed());
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GETJOBS_TEST_PROJECT_PDF", matches = "1")
    void exportsQualifiedProjectsAsARealSelectablePdf() throws Exception {
        String source = "项目规范回归（合成测试，勿用于求职）\n工作与全部指标均为合成测试设定，不代表任何人的实际经历。\n## 项目经历\n### 知识检索助手（合成案例）\n" + POINTS
                + "\n## 更多产品实践\n### 商家运营分析台（合成案例）\n" + ANALYTICS_POINTS;
        assertTrue(ResumeProjectQuality.inspect(source).passed());
        byte[] bytes = new ResumePdfService().render("项目规范回归", source);
        var output = java.nio.file.Path.of("build/project-quality-qa/合格项目排版实测.pdf");
        java.nio.file.Files.createDirectories(output.getParent());
        java.nio.file.Files.write(output, bytes);
        try (var pdf = org.apache.pdfbox.Loader.loadPDF(bytes)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
            assertEquals(1, text.split("需求洞察", -1).length - 1);
            assertEquals(1, text.split("效果评估", -1).length - 1);
            assertEquals(1, text.split("指标建模", -1).length - 1);
            assertTrue(text.contains("知识检索助手"));
            assertTrue(text.contains("商家运营分析台"));
            assertTrue(text.contains("70%"));
            assertTrue(text.contains("85%"));
            assertFalse(text.contains("**"));
            assertFalse(text.contains("##"));
            assertTrue(pdf.getNumberOfPages() >= 1);
        }
    }
}
