package com.getjobs.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.util.HashSet;
import static org.junit.jupiter.api.Assertions.*;

class ResumePdfLayoutTest {
    // Existing templates retain their exact markup; new image templates have structured-field tests.
    private static final java.util.List<ResumeTemplates.Template> ORIGINAL_TEMPLATES = ResumeTemplates.all().stream()
            .filter(template -> !ResumeImageTemplates.supports(template.id())).toList();
    @Test void simulationMarkersRemainVisibleWithoutBeingPartOfTheLargeNameTitle() {
        String html = ResumePdfService.html("合成测试", "流程测试候选人（独立模拟，非真实任职）\n求职意向：AI产品经理\n项目经历\n原型\n• 需求梳理：整理模拟需求。",
                new ResumePdfService.Layout("reference-01", 10.5, 1.6));
        assertTrue(html.contains("<h1>流程测试候选人</h1>"));
        assertTrue(html.contains("class=simulation-note"));
        assertTrue(html.contains("独立模拟，非真实任职"));
    }
    @Test void refusesUnsupportedOrNonFiniteLayoutValues() {
        assertThrows(ResponseStatusException.class, () -> new ResumePdfService.Layout("<script>", 11, 1.65));
        assertThrows(ResponseStatusException.class, () -> new ResumePdfService.Layout("standard", Double.NaN, 1.65));
        assertThrows(ResponseStatusException.class, () -> new ResumePdfService.Layout("clear", 8, 1.65));
        assertThrows(ResponseStatusException.class, () -> new ResumePdfService.Layout("compact", 11, 2.5));
    }

    @Test void allLayoutsEscapeUntrustedTextAndKeepEveryLineInOrder() {
        for (String template : java.util.List.of("standard", "clear", "compact")) {
            var html = ResumePdfService.html("Name</title><script>alert(1)</script>",
                    "Name & Contact\r\nPersonal Projects\r\n  Built <tool> with SQL\nLanguages\nEnglish: C1",
                    new ResumePdfService.Layout(template, 11, 1.5));
            assertFalse(html.contains("<script>"));
            assertFalse(html.contains("<tool>"));
            assertTrue(html.contains("Name &amp; Contact"));
            assertTrue(html.contains("<h2 class=experience-section-title>Personal Projects</h2>"));
            assertTrue(html.contains("<p>  Built &lt;tool&gt; with SQL</p>"));
            assertTrue(html.indexOf("Built &lt;tool&gt;") < html.indexOf("<h2>Languages"));
            assertTrue(html.contains("font-size:11.0pt;line-height:1.5"));
        }
        assertEquals(ResumePdfService.html("title", "content", ResumePdfService.DEFAULT_LAYOUT),
                ResumePdfService.html("title", "content"));
    }

    @Test void rendersProjectMetadataAndLabelsWithTheSameTypography() {
        String html = ResumePdfService.html("候选人", "候选人\n## 项目经历\n### 知识库 | 原型\n• 引用核验：核对原始片段。\n技能与语言\n英语");
        assertTrue(html.contains("<h2 class=experience-section-title>项目经历</h2>"));
        assertTrue(html.contains("<h3 class=\"project-header experience-entry\"><span>知识库</span><span class=project-meta>原型</span></h3>"));
        assertTrue(html.contains("<p class=project-point>• <strong>引用核验</strong> 核对原始片段。</p>"));
    }

    @Test void webViewRendersSavedTextAndLinksWithoutExecutingMarkup() {
        String source = "候选人\n教育与研究 EDUCATION & RESEARCH\n示例学校\n## 公开案例参考\n"
                + "### 文档问答｜公开项目参考\n以下为模拟示例。[官方说明](https://example.com/docs?a=1&b=2)\n"
                + "- **引用校验**　核对 <script>，记录通过率 **85%**。\n[示例](javascript:alert(1))";
        String html = new ResumePdfService().webPage("简历", source, ResumePdfService.DEFAULT_LAYOUT,
                "/resume/?document=sample", "/api/resumes/documents/sample/pdf");
        assertTrue(html.contains("<h2 class=education-section-title>教育与研究 EDUCATION &amp; RESEARCH</h2>"));
        assertTrue(html.contains("<h3>文档问答｜公开项目参考</h3>"));
        assertTrue(html.contains("<strong>引用校验</strong>　核对 &lt;script&gt;，记录通过率 <strong>85%</strong>。"));
        assertTrue(html.contains("href=\"https://example.com/docs?a=1&amp;b=2\""));
        assertTrue(html.contains("href=\"/resume/?document=sample\""));
        assertFalse(html.contains("<script>"));
        assertFalse(html.contains("href=\"javascript:"));
    }

    @Test void allReferenceTemplatesRenderDistinctLayoutsWithTheSameSectionOrder() {
        String content = "林知远\n产品经理 | lin@example.com\n\n教育经历\n南方学院 | 本科 | 2020–2024\n"
                + "工作经历\n应用团队 | 产品实习 | 2024–2025\n- 整理访谈主题。\n"
                + "## 个人项目\n### 文档助手 | 个人项目 | 2025\n• 引用校验：核对来源 <文本>。\n";
        var variants = new HashSet<String>();
        for (var template : ORIGINAL_TEMPLATES) {
            if (!template.reference()) continue;
            String html = ResumePdfService.html("示例", content, new ResumePdfService.Layout(template.id(), 11, 1.5));
            assertTrue(variants.add(html), template.name());
            assertTrue(html.contains("class=\"resume-document " + template.layout()), template.name());
            assertTrue(html.contains("<span class=project-meta>产品实习 | 2024–2025</span>"), template.name());
            assertTrue(html.contains("<strong>引用校验</strong> 核对来源 &lt;文本&gt;。"), template.name());
            int education = html.indexOf("<h2 class=education-section-title>教育经历</h2>");
            int work = html.indexOf("<h2 class=experience-section-title>工作经历</h2>");
            int projects = html.indexOf("<h2 class=experience-section-title>个人项目</h2>");
            assertTrue(education >= 0 && education < work && work < projects, template.name());
        }
        assertEquals(35, variants.size());
    }

    @Test void allTemplatesShareTypographyForPlainAndMarkdownExperienceSections() {
        String content = """
                候选人
                实习经历 PROFESSIONAL EXPERIENCE
                示例机构｜数据产品助理
                检索评测
                • 逐项核对 24 条记录，保持  两个空格。
                双语数据标注团队 实习生 2024.09-2025.03
                边界用例验收
                • 核对术语映射。
                WORK EXPERIENCE
                ### Example Ltd. | Analyst
                2025.01 — 2025.09
                #### Operations reporting
                - Reconciled two datasets.
                ## 项目经历
                ### 个人检索项目
                • 保存样例与审计记录。
                技能与语言 SKILLS & LANGUAGE
                SQL
                英语
                """;
        for (var template : ORIGINAL_TEMPLATES) {
            var layout = new ResumePdfService.Layout(template.id(), 10.5, 1.5);
            String html = ResumePdfService.html("示例", content, layout);
            assertTrue(html.contains("<h2 class=experience-section-title>实习经历 PROFESSIONAL EXPERIENCE</h2>"), template.name());
            assertTrue(html.contains("<h3 class=experience-entry>示例机构｜数据产品助理</h3>"), template.name());
            assertTrue(html.contains("<h4 class=experience-project>检索评测</h4>"), template.name());
            assertTrue(html.contains("<h4 class=experience-project>边界用例验收</h4>"), template.name());
            assertTrue(html.contains("<p>• 逐项核对 24 条记录，保持  两个空格。</p>"), template.name());
            assertTrue(html.contains("<h2 class=experience-section-title>WORK EXPERIENCE</h2>"), template.name());
            assertTrue(html.contains("<p>2025.01 — 2025.09</p>"), template.name());
            assertTrue(html.contains("<h4 class=experience-project>Operations reporting</h4>"), template.name());
            assertTrue(html.contains("<h3 class=experience-entry>个人检索项目</h3>"), template.name());
            assertTrue(html.contains("<p>SQL</p>"), template.name());
            assertFalse(html.contains("<h2 class=experience-section-title>技能与语言"), template.name());
        }
    }

    @Test void allTemplatesKeepEducationTextAndSeparateSchoolsFromResearchDetails() {
        String content = """
                候选人
                教育与研究 EDUCATION & RESEARCH
                示例大学  硕士 | 设计 | 2024–2025
                研究方向：使用 <模型>，保留  两个空格。
                Example University｜MSc｜2022–2024
                ### Research focus: Urban data | 2022–2024
                课程：与另一所大学共同开展调研。
                ## Academic Background
                ### Graduate Program
                Example University | Ph.D.
                • Coursework: Research with Example University.
                ## 工作经历
                ### 示例研究院｜研究助理
                • 整理研究资料。
                """;
        for (var template : ORIGINAL_TEMPLATES) {
            var layout = new ResumePdfService.Layout(template.id(), 10.5, 1.5);
            String html = ResumePdfService.html("示例", content, layout);
            assertTrue(html.contains("<h2 class=education-section-title>教育与研究 EDUCATION &amp; RESEARCH</h2>"), template.name());
            assertTrue(html.contains("<h3 class=education-school>示例大学  硕士 | 设计 | 2024–2025</h3>"), template.name());
            assertTrue(html.contains("<p class=education-detail>研究方向：使用 &lt;模型&gt;，保留  两个空格。</p>"), template.name());
            assertTrue(html.contains("<h3 class=education-school>Example University｜MSc｜2022–2024</h3>"), template.name());
            assertTrue(html.contains("<p class=education-detail>Research focus: Urban data | 2022–2024</p>"), template.name());
            assertTrue(html.contains("<p class=education-detail>课程：与另一所大学共同开展调研。</p>"), template.name());
            assertTrue(html.contains("<h2 class=education-section-title>Academic Background</h2>"), template.name());
            assertTrue(html.contains("<h3 class=education-school>Graduate Program</h3>"), template.name());
            assertTrue(html.contains("<h3 class=education-school>Example University | Ph.D.</h3>"), template.name());
            assertTrue(html.contains("<p class=education-detail>• Coursework: Research with Example University.</p>"), template.name());
            assertTrue(html.contains("<h3 class=experience-entry>示例研究院｜研究助理</h3>"), template.name());
        }
    }

    @Test void joinsExtractedContinuationsWhilePreservingExplicitInternshipBreaks() {
        String content = "候选人\r\n实习经历 PROFESSIONAL EXPERIENCE\r\n"
                + "### 示例机构｜实习生\r\n"
                + "• 围绕用户需求开展调研，结合现有产品工作流程和原始记录编写验收材料，完成场景梳\r\n"
                + "理交互。\r\n"
                + "• 整理数据，\r\n保持  两个空格。\r\n"
                + "• Checked the search responses against the source documents and compared the\r\n"
                + "data with the recorded results.\r\n"
                + "• 这一小条是单独的一行\r\n另起正文。\r\n"
                + "• 已把所有需求登记到材料中，提供了每周更新说明和复核标准，交付后核对完成。”\r\n"
                + "另起一段说明。\r\n"
                + "• 此行由展示时或正文内容生成，但是下面是一个有意保留的新段，因此保留，\r\n\r\n"
                + "空行后的段落。\r\n"
                + "• 前一条即使像未完成的句子也不能跨列表边界，因此保留本段原有的文字，\r\n"
                + "2.这是另一个分点。\r\n"
                + "• 收集资料，保留阶段说明，\r\n"
                + "后续计划：独立一行。\r\n"
                + "• 使用 Markdown 留下的强制换行，  \r\n保持此行。\r\n"
                + "技能与语言 SKILLS & LANGUAGE\r\n"
                + "• 在原材料中组织技能说明，\r\n保留下一行。\r\n"
                + "## 工作经历\r\n### 示例团队｜助理\r\n"
                + "• 工作职责沿用已确认的排版，\r\n接回工作说明。\r\n";
        for (var template : ORIGINAL_TEMPLATES) {
            var layout = new ResumePdfService.Layout(template.id(), 10.5, 1.5);
            String html = ResumePdfService.html("示例", content, layout);
            assertTrue(html.contains("完成场景梳理交互。</p>"), template.name());
            assertTrue(html.contains("整理数据，保持  两个空格。</p>"), template.name());
            assertTrue(html.contains("compared the data with the recorded results.</p>"), template.name());
            assertTrue(html.contains("一行</p><p>另起正文。"), template.name());
            assertTrue(html.contains("核对完成。”</p><p>另起一段说明。"), template.name());
            assertTrue(html.contains("因此保留，</p><p> </p><p>空行后的段落。"), template.name());
            assertTrue(html.contains("原有的文字，</p><p>2.这是另一个分点。"), template.name());
            assertTrue(html.contains("保留阶段说明，</p><p>后续计划：独立一行。"), template.name());
            assertTrue(html.contains("强制换行，  </p><p>保持此行。"), template.name());
            assertTrue(html.contains("技能说明，</p><p>保留下一行。"), template.name());
            assertTrue(html.contains("职责沿用已确认的排版，接回工作说明。"), template.name());
        }
    }

    @Test void reflowsWorkProjectsAndEducationWithoutCrossingNormalBoundaries() {
        String content = """
                候选人
                教育与研究 EDUCATION & RESEARCH
                示例大学｜设计硕士｜2024–2025
                ### 研究方向：分析城市更新、空间使用、建筑布局和参与式设计的研究方法，开展可达性评
                估与参数化建模。
                相关课程：学习地理信息、空间数据处理和统计建模，核对实验方法及报告的可读
                性。
                课程说明：这是独立一行。
                研究记录按学校要求分别排版，说明以下课程与阶段调查的学院来源，
                第二示例大学｜本科｜2020–2024
                工作经历 WORK EXPERIENCE
                ### 示例机构｜分析师
                按照业务数据、记录、字段定义和原始合同逐项交叉验证数据，最终完成财务差异核
                对。
                • 保持原本分点。
                • 用来检验原本已经结束的说明段，因此保留说明原有的文字及独立换行边界。
                独立正文。
                • 保留另起一段，
                　　正文用两个全角空格标记独立段落。
                ## 项目经历
                ### 示例系统
                • 指标校验：汇总线上录入记录，整理字段、统计口径、异常数据和处理办法，输出差异台
                账。
                • 归档结果：保存核对记录。
                • 请保留真正的空行，

                空行后的段落。
                ### 新项目
                • 收集用户反馈。
                ## 技能
                此段保留换行，
                独立说明。
                """;
        for (var template : ORIGINAL_TEMPLATES) {
            var layout = new ResumePdfService.Layout(template.id(), 10.5, 1.5);
            String html = ResumePdfService.html("示例", content, layout);
            assertTrue(html.contains("可达性评估与参数化建模。</p>"), template.name());
            assertTrue(html.contains("报告的可读性。</p><p class=education-detail>课程说明：这是独立一行。"), template.name());
            assertTrue(html.contains("学院来源，</p><h3 class=education-school>第二示例大学"), template.name());
            assertTrue(html.contains("完成财务差异核对。</p><p>• 保持原本分点。"), template.name());
            assertTrue(html.contains("独立换行边界。</p><p>独立正文。"), template.name());
            assertTrue(html.contains("保留另起一段，</p><p>　　正文用两个全角空格标记独立段落。"), template.name());
            assertTrue(html.contains("输出差异台账。</p><p class=project-point>• <strong>归档结果</strong>"), template.name());
            assertTrue(html.contains("请保留真正的空行，</p><p> </p><p>空行后的段落。"), template.name());
            assertTrue(html.contains("<h3 class=experience-entry>新项目</h3>"), template.name());
            assertTrue(html.contains("此段保留换行，</p><p>独立说明。"), template.name());
        }
    }
}
