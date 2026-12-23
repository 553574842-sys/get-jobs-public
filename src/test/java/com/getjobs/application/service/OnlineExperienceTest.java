package com.getjobs.application.service;

import com.getjobs.application.service.OnlineExperienceService.*;
import com.getjobs.worker.boss.BossOnlineExperience;
import com.microsoft.playwright.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

/** Hosted résumé HTML is replaced with a local fixture and all other requests are aborted. */
class OnlineExperienceTest {
    @Test void aContentIdMayChangeOnlyWhenTheEntireApprovedReplacementIsVerified() {
        var other=new Existing("keep",project("保留项目","不动原文"));
        var edited=project("库存分析改名","更新内容");
        var change=new Change(0,Action.UPDATE,ORIGINAL,edited,null);
        var before=new Snapshot("account",List.of(ORIGINAL,other));
        var after=new Snapshot("account",List.of(new Existing("new-content-id",edited),other));
        assertEquals("new-content-id",OnlineExperienceService.verifiedEntry(before,after,change).id());
        assertNull(OnlineExperienceService.verifiedEntry(before,new Snapshot("account",List.of(new Existing("new-content-id",edited))),change));
        assertNull(OnlineExperienceService.verifiedEntry(before,new Snapshot("account",List.of(ORIGINAL,new Existing("new-content-id",edited),other)),change));
        assertNull(OnlineExperienceService.verifiedEntry(before,new Snapshot("another-account",after.entries()),change));
    }
    @Test void educationKeepsYearPrecisionAndExistingDegreeAndSourceIdentity() {
        var original = new Entry(Kind.EDUCATION,"示例大学","","2019","2024","原文","","",false,"本科","建筑学","");
        var input = new Entry(Kind.EDUCATION,"示例大学","","2019","2024","已确认在校经历","","",false,"","建筑学","");
        var source = new SourceRef("saved-document",17,"entry-id",20,25);
        var change = OnlineExperienceService.changes(List.of(new Input(input,"education:1",false,source)),List.of(new Existing("education:1",original))).getFirst();
        assertEquals(Action.UPDATE,change.action()); assertEquals("本科",change.after().degree());
        assertEquals("2019",change.after().start()); assertEquals(source,change.source());
    }
    @Test void sourceWhitespaceAndMissingProjectRoleReuseMatchingSiteFields() {
        var before = new Entry(Kind.WORK,"示例公司","AI产品经理","2026-07","至今","原文","","",false);
        var input = new Entry(Kind.WORK,"示例公司","AI 产品经理","2026-07","至今","更新职责","","",false);
        var change = OnlineExperienceService.changes(List.of(new Input(input,"",false)),List.of(new Existing("work:1",before))).getFirst();
        assertEquals(Action.UPDATE,change.action()); assertEquals("AI产品经理",change.after().role());
        var project = new Entry(Kind.PROJECT,"库存分析","","2022-03","2022-05","更新内容","","",false);
        var changed = OnlineExperienceService.changes(List.of(new Input(project,ORIGINAL.id(),false)),List.of(ORIGINAL)).getFirst();
        assertEquals(Action.UPDATE,changed.action()); assertEquals(ORIGINAL.entry().role(),changed.after().role());
    }
    private static final Existing ORIGINAL = new Existing("project:10",
            entry(Kind.PROJECT, "库存分析", "项目成员", "2022-03", "2022-05", "原项目描述", "原业绩", "", false));

    @Test void matchesByNameAndMonthAndPreservesMissingOptionalFields() {
        Entry updated = project("库存分析", "更新项目描述");
        var changes = OnlineExperienceService.changes(List.of(input(updated), input(updated)), List.of(ORIGINAL));
        assertEquals(Action.UPDATE, changes.get(0).action());
        assertEquals(ORIGINAL, changes.get(0).before());
        assertEquals("原业绩", changes.get(0).after().achievement());
        assertEquals(Action.BLOCKED, changes.get(1).action());
        assertEquals(Action.UNCHANGED, OnlineExperienceService.changes(List.of(input(ORIGINAL.entry())), List.of(ORIGINAL)).getFirst().action());
    }

    @Test void sameTitleWithDifferentDatesRequiresAChoice() {
        var otherSeason = entry(Kind.PROJECT, "库存分析", "项目成员", "2024-03", "2024-05", "最新原文", "", "", false);
        assertEquals(Action.BLOCKED, OnlineExperienceService.changes(List.of(input(otherSeason)), List.of(ORIGINAL)).getFirst().action());
        assertEquals(Action.UPDATE, OnlineExperienceService.changes(List.of(new Input(otherSeason, ORIGINAL.id(), false)), List.of(ORIGINAL)).getFirst().action());
        assertEquals(Action.ADD, OnlineExperienceService.changes(List.of(new Input(otherSeason, "", true)), List.of(ORIGINAL)).getFirst().action());
    }

    @Test void missingFactsAndSimulatedEmploymentCannotBeSaved() {
        var noDates = entry(Kind.PROJECT, "库存分析", "项目成员", "", "", "内容描述", "", "", false);
        var simulation = entry(Kind.INTERNSHIP, "模拟科技", "实习生", "2024-06", "2024-07", "独立模拟练习", "", "软件服务", false);
        var noIndustry = entry(Kind.WORK, "示例科技", "工程师", "2024-06", "至今", "工作内容", "", "", false);
        var plan = OnlineExperienceService.changes(List.of(input(noDates), input(simulation), input(noIndustry)), List.of());
        assertTrue(plan.get(0).message().contains("起止年月"));
        assertTrue(plan.get(1).message().contains("模拟"));
        assertTrue(plan.get(2).message().contains("行业"));
    }

    @Test void aSimulatedProjectKeepsItsLabelWhenUpdating() {
        Entry simulated = entry(Kind.PROJECT, "模拟库存分析", "项目成员", "2024-06", "至今", "原文段落", "", "", true);
        var change = OnlineExperienceService.changes(List.of(input(simulated)), List.of()).getFirst();
        assertEquals("模拟项目\n原文段落", change.after().description());
        var update = entry(Kind.PROJECT, simulated.name(), simulated.role(), simulated.start(), simulated.end(), "已确认新段落", "", "", false);
        var result = OnlineExperienceService.changes(List.of(input(update)), List.of(new Existing("project:12", change.after())));
        assertEquals("模拟项目\n已确认新段落", result.getFirst().after().description());
    }

    @Nested
    @EnabledIfEnvironmentVariable(named = "GETJOBS_BROWSER_TEST", matches = "1")
    class BrowserWorkflow {
        private Playwright playwright;
        private Browser browser;
        private Page page;
        private OnlineExperienceService.Workflow workflow;

        @BeforeEach void open() throws Exception {
            System.setProperty("playwright.cli.dir", Path.of("build/patchright-driver").toAbsolutePath().toString());
            playwright = Playwright.create();
            browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true));
            page = browser.newPage();
            page.setDefaultTimeout(3000);
            String fixture = Files.readString(Path.of("src/test/fixtures/boss-online-experience.html"));
            page.route("**/*", route -> {
                if (BossOnlineExperience.URL.equals(route.request().url())) {
                    route.fulfill(new Route.FulfillOptions().setContentType("text/html; charset=UTF-8").setBody(fixture));
                } else route.abort();
            });
            page.navigate(BossOnlineExperience.URL);
            page.evaluate("(rows) => window.seed(rows)", List.of(Map.of(
                    "id", 10, "kind", "PROJECT", "name", "库存分析", "role", "项目成员",
                    "start", "2022-03", "end", "2022-05", "description", "原项目描述", "achievement", "原业绩")));
            workflow = new OnlineExperienceService.Workflow(() -> new BossOnlineExperience(page));
        }

        @AfterEach void close() {
            if (browser != null) browser.close();
            if (playwright != null) playwright.close();
        }

        @Test void previewsAndAddsOnlyTheAuthorizedEntryThenReadsItBack() {
            var preview = workflow.preview(List.of(input(project("客户调研", "访谈记录\n分析报告")), input(project("另一条经历", "保持待选"))));
            assertEquals("ready", preview.status(), preview.message());
            assertEquals(List.of(Action.ADD, Action.ADD), preview.changes().stream().map(Change::action).toList());
            assertEquals("expired", workflow.save(preview.token(), 0).status());
            var staged = workflow.stage(preview.token(), 0);
            assertEquals("ready_to_save", staged.status(), staged.fields().toString());
            assertEquals(0, saves());
            assertEquals("expired", workflow.save(preview.token(), 1).status());
            var saved = workflow.save(preview.token(), 0);
            assertEquals("verified", saved.status(), saved.message());
            assertEquals(1, saves());
            assertEquals("expired", workflow.save(preview.token(), 0).status());
            var current = workflow.preview(List.of(input(project("客户调研", "访谈记录\n分析报告"))));
            assertEquals(List.of("库存分析", "客户调研"), current.existing().stream().map(row -> row.entry().name()).toList());
            assertEquals(Action.UNCHANGED, current.changes().getFirst().action());
        }

        @Test void revisesExistingRowWithoutDuplicatingOrErasingAchievement() {
            var preview = workflow.preview(List.of(input(project("库存分析", "更新项目描述"))));
            assertEquals(ORIGINAL, preview.changes().getFirst().before());
            assertEquals("ready_to_save", workflow.stage(preview.token(), 0).status());
            assertEquals("verified", workflow.save(preview.token(), 0).status());
            var current = workflow.preview(List.of(input(project("库存分析", "更新项目描述"))));
            assertEquals(1, current.existing().size());
            assertEquals("project:10", current.existing().getFirst().id());
            assertEquals("原业绩", current.existing().getFirst().entry().achievement());
        }

        @Test void anExplicitInternshipTitleCanUseTheUneditableSharedWorkSectionWithoutRecreatingTheRecord(){
            page.evaluate("(rows)=>{window.seed(rows);localStorage.noTypeSwitch='1'}",List.of(Map.of(
                    "id",20,"kind","WORK","name","隔离科技","role","AI产品经理实习生","industry","软件服务",
                    "start","2025-04","end","2025-07","description","旧正文","privacy",true)));
            Entry actual=entry(Kind.INTERNSHIP,"隔离科技","AI产品经理实习生","2025-04","2025-07","已核实正文","","",false);
            var preview=workflow.preview(List.of(new Input(actual,"work:20",false)));
            var change=preview.changes().getFirst();assertEquals(Action.UPDATE,change.action());assertEquals(Kind.WORK,change.after().kind());assertTrue(change.message().contains("共用工作栏目"));
            assertEquals("ready_to_save",workflow.stage(preview.token(),0).status());assertEquals("verified",workflow.save(preview.token(),0).status());
            var after=workflow.preview(List.of(new Input(actual,"work:20",false)));assertEquals(1,after.existing().size());assertEquals(Action.UNCHANGED,after.changes().getFirst().action());assertEquals("AI产品经理实习生",after.existing().getFirst().entry().role());
        }

        @Test void internshipRequiresExactIndustryAndPositionAndDoesNotChangePrivacy() {
            Entry internship = entry(Kind.INTERNSHIP, "隔离科技", "数据分析实习生", "2018-06", "至今",
                    "保留本人已核对的实习描述", "", "软件服务", false);
            var preview = workflow.preview(List.of(input(internship)));
            var paused = workflow.stage(preview.token(), 0);
            assertEquals("needs_input", paused.status(), paused.fields().toString());
            assertEquals(List.of("职位名称", "所属行业"), paused.fields());
            assertEquals(0, saves());
            page.locator("input[name='industry']").click();
            page.getByText("软件服务").click();
            page.locator("input[name='role']").click();
            page.getByText("数据分析实习生").click();
            page.locator("input[name='privacy']").check();
            assertTrue(workflow.recheck(preview.token(), 0).fields().contains("表单中其他字段（请恢复网站原值）"));
            page.locator("input[name='privacy']").uncheck();
            var ready = workflow.recheck(preview.token(), 0);
            assertEquals("ready_to_save", ready.status(), ready.fields().toString());
            var saved = workflow.save(preview.token(), 0);
            assertEquals("verified", saved.status(), saved.message());
            var current = workflow.preview(List.of(input(internship)));
            assertEquals(Kind.INTERNSHIP, current.existing().getFirst().entry().kind());
        }

        @Test void updatingExistingWorkKeepsItsIndustryAndPrivacy() {
            page.evaluate("(rows) => window.seed(rows)", List.of(Map.of(
                    "id", 20, "kind", "WORK", "name", "隔离科技", "role", "软件工程师", "industry", "软件服务",
                    "start", "2020-01", "end", "2022-05", "description", "原工作描述", "privacy", true)));
            var work = entry(Kind.WORK, "隔离科技", "软件工程师", "2020-01", "2022-05",
                    "已核实的新描述", "", "", false);
            var preview = workflow.preview(List.of(input(work)));
            assertEquals(Action.UPDATE, preview.changes().getFirst().action());
            var staged = workflow.stage(preview.token(), 0);
            assertEquals("ready_to_save", staged.status(), staged.fields().toString());
            assertEquals("软件服务", staged.priorIndustry());
            assertEquals("verified", workflow.save(preview.token(), 0).status());
            assertEquals(true, page.evaluate("() => JSON.parse(localStorage.entries)[0].privacy"));
        }

        @Test void formChangesAfterConfirmationInvalidateTheSave() {
            var preview = workflow.preview(List.of(input(project("库存分析", "拟写内容"))));
            assertEquals("ready_to_save", workflow.stage(preview.token(), 0).status());
            page.locator("textarea[name='description']").fill("意外修改");
            assertEquals("stale_form", workflow.save(preview.token(), 0).status());
            assertEquals("needs_input", workflow.recheck(preview.token(), 0).status());
            assertEquals(0, saves());
        }

        @Test void failedSaveConsumesThePlanAndKeepsTheExistingRecord() {
            page.evaluate("() => localStorage.state='save_fail'");
            var preview = workflow.preview(List.of(input(project("库存分析", "拟写内容"))));
            assertEquals("ready_to_save", workflow.stage(preview.token(), 0).status());
            assertEquals("save_failed", workflow.save(preview.token(), 0).status());
            assertEquals("expired", workflow.save(preview.token(), 0).status());
            assertEquals(1, saves());
            assertEquals("原项目描述", workflow.preview(List.of(input(project("库存分析", "拟写内容")))).existing().getFirst().entry().description());
        }

        @Test void changedReadbackIsReportedAndCannotRetryTheSameWrite() {
            page.evaluate("() => localStorage.state='different'");
            var preview = workflow.preview(List.of(input(project("库存分析", "拟写内容"))));
            assertEquals("ready_to_save", workflow.stage(preview.token(), 0).status());
            assertEquals("readback_mismatch", workflow.save(preview.token(), 0).status());
            assertEquals("expired", workflow.save(preview.token(), 0).status());
            assertEquals(1, saves());
        }

        @Test void expiredLoginAndWebsiteVerificationPauseWithoutSaving() {
            var selection = List.of(input(project("库存分析", "拟写内容")));
            var preview = workflow.preview(selection);
            page.evaluate("() => localStorage.state='login'");
            assertEquals("login_required", workflow.stage(preview.token(), 0).status());
            page.evaluate("() => localStorage.state='captcha'");
            assertEquals("verification_required", workflow.preview(selection).status());
            assertEquals(0, saves());
            page.evaluate("() => delete localStorage.state");
            assertEquals("ready", workflow.preview(selection).status());
        }

        private int saves() { return ((Number) page.evaluate("() => Number(localStorage.saves || 0)")).intValue(); }
    }

    private static Input input(Entry entry) { return new Input(entry, "", false); }

    private static Entry project(String name, String content) {
        return entry(Kind.PROJECT, name, "项目成员", "2022-03", "2022-05", content, "", "", false);
    }

    private static Entry entry(Kind kind, String name, String role, String start, String end, String description,
                               String achievement, String industry, boolean simulated) {
        return new Entry(kind, name, role, start, end, description, achievement, industry, simulated);
    }
}
