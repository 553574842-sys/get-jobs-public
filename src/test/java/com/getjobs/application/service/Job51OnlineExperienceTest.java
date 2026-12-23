package com.getjobs.application.service;

import com.getjobs.application.service.OnlineExperienceService.*;
import com.getjobs.worker.online.Job51OnlineExperience;
import com.getjobs.worker.online.OnlineResumePortal;
import com.microsoft.playwright.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "GETJOBS_BROWSER_TEST", matches = "1")
class Job51OnlineExperienceTest {
    private static Playwright playwright;
    private static Browser browser;
    private Page page;
    private OnlineExperienceService.Workflow workflow;

    @BeforeAll static void launch() {
        System.setProperty("playwright.cli.dir", Path.of("build/patchright-driver").toAbsolutePath().toString());
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true));
    }

    @AfterAll static void shutdown() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @BeforeEach void open() throws Exception {
        page = browser.newPage();
        page.setDefaultTimeout(3500);
        String fixture = Files.readString(Path.of("src/test/fixtures/job51-online-experience.html"));
        page.route("**/*", route -> {
            String url = route.request().url();
            if (OnlineResumePortal.JOB51_URL.equals(url) || "https://www.51job.com/login".equals(url)) {
                route.fulfill(new Route.FulfillOptions().setContentType("text/html; charset=UTF-8")
                        .setBody(url.endsWith("/login") ? "<body>扫码登录</body>" : fixture));
            } else route.abort();
        });
        var portal = new OnlineResumePortal("51job", "51job", OnlineResumePortal.JOB51_URL, page);
        workflow = new OnlineExperienceService.Workflow(() -> new Job51OnlineExperience(portal),
                OnlineExperienceService::job51DescriptionChanges, "51job", "仅描述更新");
        page.navigate(OnlineResumePortal.JOB51_URL);
    }

    @AfterEach void close() { if (page != null && !page.isClosed()) page.close(); }

    @Test void aConfirmedUpdateWritesOnlyTheSelectedDescriptionAndReadsItBack() {
        Input work = work("拟更新的文本\n第二行");
        var plan = workflow.preview(List.of(work, project("暂不保存")));
        assertEquals("ready", plan.status(), plan.message());
        assertEquals("隔离简历", plan.resumeLabel());
        assertEquals(List.of(Action.UPDATE, Action.UPDATE), plan.changes().stream().map(Change::action).toList());
        assertEquals("expired", workflow.save(plan.token(), 0).status());
        assertEquals("ready_to_save", workflow.stage(plan.token(), 0).status());
        assertEquals(0, saves());
        assertEquals("expired", workflow.save(plan.token(), 1).status());
        Step saved = workflow.save(plan.token(), 0);
        assertEquals("verified", saved.status(), saved.message());
        assertEquals(1, saves());
        var current = workflow.preview(List.of(work, project("暂不保存")));
        assertEquals(plan.existing().getFirst().id(), current.existing().getFirst().id());
        assertEquals(Action.UNCHANGED, current.changes().getFirst().action());
        assertEquals(plan.existing().get(1), current.existing().get(1));
        assertEquals(plan.existing().getLast(), current.existing().getLast());
        assertEquals(true, page.evaluate("() => JSON.parse(localStorage.rows)[0].metadata"));
    }

    @Test void projectDescriptionIsReadWithoutItsTemplatePadding() {
        var plan = workflow.preview(List.of(project("拟更新的项目文本")));
        assertEquals("原项目描述", plan.changes().getFirst().before().entry().description());
        assertEquals("ready_to_save", workflow.stage(plan.token(), 0).status());
        assertEquals("verified", workflow.save(plan.token(), 0).status());
    }

    @Test void internshipKeepsItsTypeWhenUpdatingTheWorkDescriptionField() {
        var plan = workflow.preview(List.of(entry(Kind.INTERNSHIP, "隔离设计", "产品实习生",
                "2024-03", "2024-06", "更新实习内容", "")));
        assertEquals(Action.UPDATE, plan.changes().getFirst().action());
        assertEquals("ready_to_save", workflow.stage(plan.token(), 0).status());
        assertEquals("verified", workflow.save(plan.token(), 0).status());
    }

    @Test void blocksAddsDuplicateSelectionsAndChangesOutsideDescription() {
        var plan = workflow.preview(List.of(work("新描述"), work("另一个描述"),
                entry(Kind.WORK, "另一公司", "工程师", "2024-07", "至今", "新增正文", ""),
                entry(Kind.WORK, "隔离科技", "数据工程师", "", "至今", "缺失年月", ""),
                entry(Kind.PROJECT, "库存分析", "负责人", "2025-01", "2025-03", "试图加角色", ""),
                entry(Kind.WORK, "隔离科技", "数据工程师", "2024-07", "至今", "同公司但添加行业", "互联网")));
        assertEquals(List.of(Action.UPDATE, Action.BLOCKED, Action.BLOCKED, Action.BLOCKED, Action.BLOCKED, Action.BLOCKED),
                plan.changes().stream().map(Change::action).toList());
        assertEquals("invalid", workflow.stage(plan.token(), 1).status());
        assertEquals(0, saves());
    }

    @Test void pausesWhenOtherFormFieldsChange() {
        var first = workflow.preview(List.of(work("拟更新")));
        assertEquals("ready_to_save", workflow.stage(first.token(), 0).status());
        page.locator("input[name=keep]").uncheck();
        assertEquals("stale", workflow.save(first.token(), 0).status());
        assertTrue(page.isClosed());
    }

    @Test void aServerValidationFailureCannotBeRetriedUsingTheSameAuthorization() {
        mode("fail");
        var plan = workflow.preview(List.of(work("待填写")));
        assertEquals("ready_to_save", workflow.stage(plan.token(), 0).status());
        assertEquals("save_failed", workflow.save(plan.token(), 0).status());
        assertEquals("expired", workflow.save(plan.token(), 0).status());
        assertEquals(1, saves());
        assertNull(page.evaluate("() => localStorage.rows ?? null"));
    }

    @Test void reportsReadbackMismatchAndAnAppGate() {
        mode("app");
        var plan = workflow.preview(List.of(work("待填写")));
        assertEquals("website_app_required", workflow.stage(plan.token(), 0).status());
        assertEquals(0, saves());
        page.locator("[role=dialog]").evaluate("el => el.remove()");
        mode("different");
        var retry = workflow.preview(List.of(work("待填写")));
        assertEquals("ready_to_save", workflow.stage(retry.token(), 0).status());
        assertEquals("readback_mismatch", workflow.save(retry.token(), 0).status());
        assertEquals(1, saves());
    }

    @Test void loginRequiredBeforeSubmissionPreventsTheClick() {
        var plan = workflow.preview(List.of(work("待填写")));
        assertEquals("ready_to_save", workflow.stage(plan.token(), 0).status());
        page.navigate("https://www.51job.com/login");
        assertEquals("login_required", workflow.save(plan.token(), 0).status());
        assertEquals(0, saves());
    }

    @Test void aDifferentResumeWithTheSameNameAndCardsCannotReuseThePreview() {
        var plan = workflow.preview(List.of(work("待填写")));
        page.evaluate("() => localStorage.selection = 'second'");
        assertEquals("choose_resume", workflow.stage(plan.token(), 0).status());
        assertEquals(0, saves());
    }

    private void mode(String value) { page.evaluate("value => localStorage.mode = value", value); }
    private int saves() { return ((Number) page.evaluate("() => Number(localStorage.saves || 0)")).intValue(); }
    private static Input work(String description) {
        return entry(Kind.WORK, "隔离科技", "数据工程师", "2024-07", "至今", description, "");
    }
    private static Input project(String description) {
        return entry(Kind.PROJECT, "库存分析", "", "2025-01", "2025-03", description, "");
    }
    private static Input entry(Kind kind, String name, String role, String start, String end, String description, String industry) {
        return new Input(new Entry(kind, name, role, start, end, description, "", industry, false), "", false);
    }
}
