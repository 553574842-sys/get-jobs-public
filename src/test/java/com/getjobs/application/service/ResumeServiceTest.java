package com.getjobs.application.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ResumeServiceTest {
    @TempDir Path directory;
    SQLiteDataSource source;
    AiService ai;
    ResumeService service;
    final String original = "张三\r\n\r\n工作经历\r\n  负责处理 10 份报表。\r\n已确认内容  原样保留。\n";
    final String valid = """
            {"summary":"可以突出报表工作。","strengths":["有处理报表的经历"],"gaps":[],"questions":["报表处理频率是多少？"],
            "keywords":["报表"],"suggestions":[{"line":4,"before":"  负责处理 10 份报表。",
            "after":"  处理报表 10 份。","reason":"减少模糊表述。","evidenceLines":[4]}]}
            """;

    @BeforeEach void setup() {
        source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("resume.db"));
        ai = mock(AiService.class);
        when(ai.sendRequest(anyString())).thenReturn(valid);
        service = new ResumeService(source, ai);
        service.initialize();
    }

    @Test void acceptsOnlySelectedLineAndKeepsMasterAndEveryOtherByteUntouched() {
        var master = service.create("我的母版", original);
        var review = service.analyze(master.id(), 1, "数据分析", "负责报表分析");
        assertEquals(original, review.content());
        var accepted = service.decide(review.id(), 0, "ACCEPTED", review.revision());
        assertEquals(original.replace("  负责处理 10 份报表。", "  处理报表 10 份。"), accepted.content());
        assertEquals(original, service.document(master.id()).content());
        assertEquals(List.of("报表"), accepted.matchedKeywords());
        var undone = service.decide(review.id(), 0, "PENDING", accepted.revision());
        assertEquals(original, undone.content());
        assertThrows(ResponseStatusException.class, () -> service.saveVersion(review.id(), "岗位版本", undone.revision()));
        var rejected = service.decide(review.id(), 0, "REJECTED", undone.revision());
        assertEquals(original, rejected.content());
    }

    @Test void persistsIndependentLayoutAcrossRestartsWithoutChangingConfirmedContent() {
        var first = service.create("General resume", original);
        var second = service.create("Another role", "Name\nExperience\nVerified original");
        assertEquals(ResumePdfService.DEFAULT_LAYOUT, service.layout(first.id()));
        var layout = new ResumePdfService.Layout("compact", 11, 1.5);
        service.saveLayout(first.id(), layout);
        var restarted = new ResumeService(source, ai);
        restarted.initialize();
        assertEquals(layout, restarted.layout(first.id()));
        assertEquals(ResumePdfService.DEFAULT_LAYOUT, restarted.layout(second.id()));
        assertEquals(original, restarted.document(first.id()).content());
        assertEquals(1, restarted.document(first.id()).revision());
        assertThrows(ResponseStatusException.class, () -> restarted.saveLayout("missing", layout));
    }

    @Test void migratesLegacyLayoutsAndPersistsOptionalPhotoWithoutEditingResumeText() throws Exception {
        var document = service.create("照片版式", original);
        service.saveLayout(document.id(), new ResumePdfService.Layout("reference-36", 10.5, 1.6));
        new org.springframework.jdbc.core.JdbcTemplate(source).execute("ALTER TABLE resume_layouts DROP COLUMN photo_data");
        var restarted = new ResumeService(source, ai);
        restarted.initialize();
        assertNull(restarted.layout(document.id()).photo());
        var layout = new ResumePdfService.Layout("reference-39", 11, 1.5, ResumeImageTemplatesTest.photo());
        restarted.saveLayout(document.id(), layout);
        var again = new ResumeService(source, ai);
        again.initialize();
        assertEquals(layout, again.layout(document.id()));
        assertEquals(original, again.document(document.id()).content());
        assertEquals(1, again.document(document.id()).revision());
    }

    @Test void restoresResearchDraftAndEditsWithoutChangingItsEvidenceOrMaster() {
        var master = service.create("我的母版", original);
        var evidence = new ResumeResearchCase.Evidence("已核验的公开资料", List.of("https://example.org/source"));
        var generated = new ResumeResearchCase.Draft("独立模拟项目", List.of(
                new ResumeResearchCase.Work("样本整理", "整理公开数据", "待补原始记录", List.of(evidence))), "模拟说明");
        assertTrue(service.researchDraft().isEmpty());
        var saved = service.saveResearchDraft("已选案例", "目标岗位描述", generated);
        service.editResearchDraft(saved.id(), saved.revision(), "  整理公开样本\n\n保留换行。");

        var restarted = new ResumeService(source, ai);
        restarted.initialize();
        var restored = restarted.researchDraft().orElseThrow();
        assertEquals(saved.id(), restored.id());
        assertEquals(2, restored.revision());
        assertEquals("已选案例", restored.markdown());
        assertEquals("目标岗位描述", restored.jobDescription());
        assertEquals(generated, restored.draft());
        assertEquals("  整理公开样本\n\n保留换行。", restored.editedBody());
        assertEquals(master, restarted.document(master.id()));
        assertThrows(ResponseStatusException.class, () -> restarted.editResearchDraft(saved.id(), 1, "过期编辑"));

        var next = restarted.saveResearchDraft("新案例", null, generated);
        assertEquals(next, restarted.researchDraft().orElseThrow());
        assertNull(next.editedBody());
        assertThrows(ResponseStatusException.class, () -> restarted.editResearchDraft(saved.id(), 2, "旧草稿编辑"));
        verifyNoInteractions(ai);
    }

    @Test void composesDailyWorkIntoItsOwnPracticeSection() {
        var work = List.of(
                new ResumeResearchCase.Work("样本整理", "整理 20 条模拟样本。", "模拟", List.of()),
                new ResumeResearchCase.Work("指标复核", "复核通过率 80%。", "模拟", List.of()),
                new ResumeResearchCase.Work("原型交付", "交付 3 份原型。", "模拟", List.of()));
        var saved = service.saveResearchDraft("签名参考", "测试 JD",
                new ResumeResearchCase.Draft("知识库问答｜独立模拟练习", work, "模拟练习", "daily"));
        assertEquals("daily", service.researchDraft().orElseThrow().draft().referenceType());
        var version = service.researchResume(saved.id(), 1, "", 0, List.of(0, 1, 2));
        assertTrue(version.content().contains("## 独立模拟练习"));
        assertFalse(version.content().contains("公开案例参考"));
    }

    @Test void composesSelectedResearchIntoAnIdempotentVersionAndPreservesSavedEdits() {
        String material = "候选人\n项目经历\n原有项目\n• 需求梳理：整理需求，覆盖率80%。\n• 效果评估：核对答案，通过率90%。\n• 原型交付：交付原型。\n技能\nSQL";
        var master = service.create("我的母版", material);
        var work = List.of(
                new ResumeResearchCase.Work("样本整理", "整理 20 条合成样本，模拟覆盖率 90%。", "模拟", List.of()),
                new ResumeResearchCase.Work("指标复核", "复核通过率 80%。", "模拟", List.of()),
                new ResumeResearchCase.Work("原型交付", "交付 3 份原型。", "模拟", List.of()));
        var saved = service.saveResearchDraft("签名案例", "测试 JD",
                new ResumeResearchCase.Draft("样例企业｜独立模拟项目", work, "虚构测试"));
        var version = service.researchResume(saved.id(), saved.revision(), master.id(), 1, List.of(0, 1, 2));
        assertEquals("VERSION", version.kind());
        assertEquals(master.id(), version.sourceId());
        assertEquals(master, service.document(master.id()));
        assertTrue(version.content().contains("样例企业｜独立模拟项目"));
        assertTrue(version.content().indexOf("原型交付") < version.content().indexOf("技能"));
        assertEquals(version, service.researchResume(saved.id(), 1, master.id(), 1, List.of(2, 1, 0)));
        assertThrows(ResponseStatusException.class, () -> service.researchResume(saved.id(), 1, master.id(), 1, List.of(0)));
        service.editResearchDraft(saved.id(), 1, "用户已确认的正文\n\n保留原有格式。");
        var edited = service.researchResume(saved.id(), 2, master.id(), 1, List.of(0, 1, 2));
        assertTrue(edited.content().contains("用户已确认的正文\n\n保留原有格式。"));
        assertEquals("用户已确认的正文\n\n保留原有格式。", service.researchDraft().orElseThrow().editedBody());
        assertEquals(work, service.researchDraft().orElseThrow().draft().work());
        service.update(master.id(), "新母版", original, 1);
        service.editResearchDraft(saved.id(), 2, "下一次编辑");
        assertThrows(ResponseStatusException.class, () -> service.researchResume(saved.id(), 3, master.id(), 1, List.of(0, 1, 2)));
        verifyNoInteractions(ai);
    }

    @Test void persistsDecisionsAndCreatesAnImmutableIdempotentVersionWithoutOverwritingMaster() {
        var master = service.create("母版", original);
        var review = service.analyze(master.id(), 1, "数据分析", "负责报表");
        var accepted = service.decide(review.id(), 0, "ACCEPTED", 1);
        var restarted = new ResumeService(source, ai);
        restarted.initialize();
        assertEquals(accepted.content(), restarted.review(review.id()).content());
        var version = restarted.saveVersion(review.id(), "数据分析版本", accepted.revision());
        assertEquals("VERSION", version.kind());
        assertEquals(accepted.content(), version.content());
        assertEquals(version.id(), restarted.saveVersion(review.id(), "重复请求", accepted.revision()).id());
        assertThrows(ResponseStatusException.class, () -> restarted.update(version.id(), "变更", "变更", 1));
        assertThrows(ResponseStatusException.class, () -> restarted.decide(review.id(), 0, "REJECTED", accepted.revision()));
        assertEquals(original, restarted.document(master.id()).content());
    }

    @Test void rejectsStaleEditsRatherThanLosingAnotherWindowsChanges() {
        var master = service.create("母版", original);
        service.update(master.id(), "母版", original + "补充", 1);
        assertThrows(ResponseStatusException.class, () -> service.update(master.id(), "旧窗口", original, 1));
        assertThrows(ResponseStatusException.class, () -> service.analyze(master.id(), 1, "分析", "报表"));
        verifyNoInteractions(ai);
        assertEquals(original + "补充", service.document(master.id()).content());
    }

    @Test void rejectsUnsupportedMetricsWrongSourceLinesDuplicateEditsAndIncompleteResponses() {
        assertThrows(ResponseStatusException.class, () -> ResumeService.parseAnalysis(valid.replace("处理报表 10 份", "处理报表 100 份"), original, "报表"));
        assertThrows(ResponseStatusException.class, () -> ResumeService.parseAnalysis(valid.replace("处理报表 10 份", "处理报表 10 万份"), original, "报表"));
        assertThrows(ResponseStatusException.class, () -> ResumeService.parseAnalysis(valid.replace("负责处理 10 份报表", "处理 10 份报表"), original, "报表"));
        assertThrows(ResponseStatusException.class, () -> ResumeService.parseAnalysis(valid.replace("\"line\":4", "\"line\":5"), original, "报表"));
        assertThrows(ResponseStatusException.class, () -> ResumeService.parseAnalysis(valid.replace("\"evidenceLines\":[4]", "\"evidenceLines\":[3]"), original, "报表"));
        assertThrows(ResponseStatusException.class, () -> ResumeService.parseAnalysis(valid.replace("\"questions\":[\"报表处理频率是多少？\"],", ""), original, "报表"));
        assertThrows(ResponseStatusException.class, () -> ResumeService.parseAnalysis(valid.substring(0, 50), original, "报表"));
        assertThrows(ResponseStatusException.class, () -> ResumeService.parseAnalysis(valid + "{}", original, "报表"));
        String repeated = valid.replace("}]}", ",\"extra\":1},{\"line\":4,\"before\":\"  负责处理 10 份报表。\",\"after\":\"处理报表。\",\"reason\":\"重复\",\"evidenceLines\":[4]}]}");
        assertThrows(ResponseStatusException.class, () -> ResumeService.parseAnalysis(repeated, original, "报表"));
    }

    @Test void failsWholeReviewWithoutSavingPartialSuggestions() {
        var master = service.create("母版", original);
        when(ai.sendRequest(anyString())).thenReturn(valid.replace("处理报表 10 份", "处理报表 100 份"));
        assertThrows(ResponseStatusException.class, () -> service.analyze(master.id(), 1, "分析", "报表"));
        assertTrue(service.workspace().reviews().isEmpty());
        assertEquals(original, service.document(master.id()).content());
    }

    @Test void permitsAnHonestDiagnosisWithNoEditsOrInventedScore() {
        String noEdits = "{\"summary\":\"需要补充事实\",\"strengths\":[],\"gaps\":[],\"questions\":[\"项目职责是什么？\"],\"keywords\":[],\"suggestions\":[]}";
        when(ai.sendRequest(anyString())).thenReturn(noEdits);
        var master = service.create("母版", original);
        var review = service.analyze(master.id(), 1, "分析", "报表");
        assertEquals(original, service.saveVersion(review.id(), "原文版本", 1).content());
    }

    @Test void requiresAndPersistsExplicitConfirmationOfNewSkillsAndStrongerResponsibilities() {
        when(ai.sendRequest(anyString())).thenReturn(valid.replace("处理报表 10 份。", "独立主导使用 SQL 处理报表 10 份。"));
        var master = service.create("母版", original);
        var review = service.analyze(master.id(), 1, "分析", "使用 SQL 处理报表");
        assertEquals(2, review.factWarnings().get(0).size());
        assertThrows(ResponseStatusException.class, () -> service.decide(review.id(), 0, "ACCEPTED", 1));
        var accepted = service.decide(review.id(), 0, "ACCEPTED", 1, true);
        assertTrue(accepted.analysis().suggestions().getFirst().factsConfirmed());
        assertEquals(original, service.document(master.id()).content());
        var restarted = new ResumeService(source, ai);
        restarted.initialize();
        assertTrue(restarted.review(review.id()).analysis().suggestions().getFirst().factsConfirmed());
        assertEquals(accepted.content(), restarted.saveVersion(review.id(), "已核实版本", accepted.revision()).content());
    }

    @Test void acceptsCrlfCodeFencesButRejectsInventedChineseQuantitiesAndIdentityEdits() {
        assertEquals(1, ResumeService.parseAnalysis("```json\r\n" + valid + "\r\n```", original, "报表").suggestions().size());
        assertThrows(ResponseStatusException.class, () -> ResumeService.parseAnalysis(valid.replace("处理报表 10 份。", "处理报表一百份。"), original, "报表"));
        assertThrows(ResponseStatusException.class, () -> ResumeService.parseAnalysis(valid.replace("\"line\":4", "\"line\":4294967300"), original, "报表"));
        String identity = valid.replace("  负责处理 10 份报表。", "公司：示例公司").replace("  处理报表 10 份。", "公司：另一公司");
        assertThrows(ResponseStatusException.class, () -> ResumeService.parseAnalysis(identity, original.replace("  负责处理 10 份报表。", "公司：示例公司"), "报表"));
    }

    @Test void readsFirstVersionReviewJsonWithoutTheNewConfirmationField() {
        var master = service.create("旧母版", original);
        var review = service.analyze(master.id(), 1, "分析", "报表");
        var db = new org.springframework.jdbc.core.JdbcTemplate(source);
        db.update("UPDATE resume_reviews SET analysis = replace(replace(analysis, ?, ''), ?, '') WHERE id = ?",
                ",\"factsConfirmed\":false", ",\"plan\":null", review.id());
        var reloaded = service.review(review.id());
        assertEquals(original, reloaded.content());
        assertFalse(reloaded.analysis().suggestions().getFirst().factsConfirmed());
        assertTrue(service.decide(review.id(), 0, "ACCEPTED", 1).content().contains("处理报表 10 份。"));
    }

    @Test void selectsVerifiedProjectLinesWithoutChangingOtherTextOrDuplicatingLastLine() {
        String text = "候选人\r\n教育经历\r\n某大学\r\n项目经历\r\n报表助手\r\n• 处理报表 10 份。\r\n• 核对结果，通过率 90%。\r\n• 核对需求，覆盖率 80%。\r\n\r\n知识库\r\n• 核验引用来源，通过率 90%。\r\n• 核对检索结果，准确率 80%。\r\n• 保存原型和验收记录。";
        when(ai.sendRequest(anyString())).thenReturn("""
                {"summary":"岗位需要引用核验。","strengths":[],"gaps":[],"questions":[],"keywords":[],
                 "suggestions":[{"line":6,"before":"• 处理报表 10 份。","after":"• 完成 10 份报表。","reason":"精简","evidenceLines":[6]}],
                 "requirements":[{"text":"核验引用","evidenceLines":[11,999]},{"text":"伪造要求","evidenceLines":[6]}],
                 "projectLabels":[{"line":11,"label":"引用校验"},{"line":3,"label":"不应标注"}]}
                """);
        var master = service.create("母版", text);
        var review = service.analyze(master.id(), 1, "AI 产品", "负责核验引用", true);
        assertEquals(List.of(new ResumeProjectPlan.Requirement("核验引用", List.of(11))), review.analysis().plan().requirements());
        assertEquals(java.util.Map.of(11, "引用校验"), review.analysis().plan().labels());
        assertThrows(ResponseStatusException.class, () -> service.saveVersion(review.id(), "岗位版", 1));
        var crossed = new ResumeProjectPlan.Choice(10, List.of(new ResumeProjectPlan.Point(6, "引用校验")));
        assertThrows(ResponseStatusException.class, () -> service.selectProjects(review.id(), 1, List.of(crossed), false));
        var choice = new ResumeProjectPlan.Choice(10, List.of(new ResumeProjectPlan.Point(11, "引用校验"),
                new ResumeProjectPlan.Point(12, "效果评估"), new ResumeProjectPlan.Point(13, "交付归档")));
        var planned = service.selectProjects(review.id(), 1, List.of(choice), false);
        assertEquals("候选人\r\n教育经历\r\n某大学\r\n项目经历\r\n知识库\r\n• 引用校验：核验引用来源，通过率 90%。\r\n• 效果评估：核对检索结果，准确率 80%。\r\n• 交付归档：保存原型和验收记录。", planned.content());
        assertTrue(planned.activeSuggestions().isEmpty());
        assertThrows(ResponseStatusException.class, () -> service.selectProjects(review.id(), 1, List.of(choice), false));
        assertEquals(planned.content(), service.saveVersion(review.id(), "岗位版", planned.revision()).content());
        assertEquals(text, service.document(master.id()).content());
    }

    @Test void educationPreferenceMovesTheExactSectionAndKeepsTheSourceSnapshot() {
        String text = "候选人\r\n项目经历\r\n知识库\r\n• 校验引用，准确率 90%。\r\n• 核对来源，覆盖率 80%。\r\n• 交付原型。\r\n教育经历\r\n某大学\r\n技能与语言\r\n英语";
        when(ai.sendRequest(anyString())).thenReturn("""
                {"summary":"已有项目。","strengths":[],"gaps":[],"questions":[],"keywords":[],"suggestions":[]}
                """);
        var master = service.create("教育顺序", text);
        var review = service.analyze(master.id(), 1, "产品", "产品设计", true);
        assertTrue(review.educationCanMove());
        var plan = service.selectProjects(review.id(), 1,
                List.of(new ResumeProjectPlan.Choice(3, List.of(new ResumeProjectPlan.Point(4, "引用校验"),
                        new ResumeProjectPlan.Point(5, "来源核对"), new ResumeProjectPlan.Point(6, "原型交付")))), true);
        assertTrue(plan.analysis().plan().educationFirst());
        assertEquals("候选人\r\n教育经历\r\n某大学\r\n项目经历\r\n知识库\r\n• 引用校验：校验引用，准确率 90%。\r\n• 来源核对：核对来源，覆盖率 80%。\r\n• 原型交付：交付原型。\r\n技能与语言\r\n英语", plan.content());
        assertEquals(text, service.document(master.id()).content());
    }

    @Test void originalProjectsCanBeSavedAsAVersionWithoutAddingMetrics() {
        when(ai.sendRequest(anyString())).thenReturn("""
                {"summary":"材料待补","strengths":[],"gaps":[],"questions":[],"keywords":[],"suggestions":[]}
                """);
        String text = "候选人\n项目经历\n原有项目\n• 开发原型。";
        var master = service.create("原稿", text);
        var review = service.analyze(master.id(), 1, "产品经理", "产品设计");
        assertEquals(text, service.saveVersion(review.id(), "岗位版", 1).content());
        assertEquals(text, service.document(master.id()).content());
        String completed = "候选人\n项目经历\n原有项目\n• 需求梳理：整理需求，覆盖率 80%。\n• 效果评估：核对结果，通过率 90%。\n• 原型交付：交付原型。";
        var updated = service.update(master.id(), master.title(), completed, 1);
        var checked = service.analyze(updated.id(), updated.revision(), "产品经理", "产品设计");
        assertEquals(completed, service.saveVersion(checked.id(), "合格版本", 1).content());
    }

    @Test void combiningNewCasesPreservesEveryCharacterOfThePreviousVersion() {
        String text = "候选人\r\n项目经历\r\n原有项目\r\n• 开发原型。  \r\n专业技能\r\n已确认内容\r\n";
        var master = service.create("原稿", text);
        var work = List.of(
                new ResumeResearchCase.Work("需求梳理", "整理合成需求，模拟覆盖率 80%。", "模拟数据", List.of()),
                new ResumeResearchCase.Work("效果评估", "核对合成结果，模拟通过率 90%。", "模拟数据", List.of()),
                new ResumeResearchCase.Work("原型交付", "交付模拟原型。", "模拟工作", List.of()));
        var draft = service.saveResearchDraft("模拟案例", "产品设计", new ResumeResearchCase.Draft("示例企业｜独立模拟项目", work, "仅为独立模拟"));
        var first = service.researchResume(draft.id(), draft.revision(), master.id(), 1, List.of(0, 1, 2));
        String firstEntry = "\n### 示例企业｜独立模拟项目\n- 需求梳理：整理合成需求，模拟覆盖率 80%。\n"
                + "- 效果评估：核对合成结果，模拟通过率 90%。\n- 原型交付：交付模拟原型。\n\n";
        assertEquals(text, first.content().replace(firstEntry, ""));
        assertEquals(text, service.document(master.id()).content());
        var next = service.saveResearchDraft("另一个模拟案例", "产品设计",
                new ResumeResearchCase.Draft("另一企业｜公开项目参考", work, "仅为独立模拟", "project"));
        var second = service.researchResume(next.id(), next.revision(), first.id(), first.revision(), List.of(0, 1, 2));
        assertEquals(first.id(), second.sourceId());
        assertTrue(second.content().startsWith(first.content() + "\n\n## 公开案例参考\n\n"));
        assertEquals(first, service.document(first.id()));
    }
}
