package com.getjobs.application.service;

import com.getjobs.application.service.OnlineExperienceService.*;
import com.getjobs.worker.online.OnlineResumePortal;
import com.getjobs.worker.online.RecruitingOnlineExperience;
import com.microsoft.playwright.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "GETJOBS_BROWSER_TEST", matches = "1")
class RecruitingOnlineExperienceTest {
    private static Playwright playwright;
    private static Browser browser;
    private Page page;

    @BeforeAll static void launch() {
        System.setProperty("playwright.cli.dir", Path.of("build/patchright-driver").toAbsolutePath().toString());
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true));
    }

    @AfterAll static void stop() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @BeforeEach void open() throws Exception {
        String fixture = Files.readString(Path.of("src/test/fixtures/recruiting-online-experience.html"));
        page = browser.newPage();
        page.setDefaultTimeout(3500);
        page.route("**/*", route -> {
            String url = route.request().url();
            if (List.of("https://c.liepin.com/resume/edit", OnlineResumePortal.ZHILIAN_URL).contains(url)) {
                route.fulfill(new Route.FulfillOptions().setContentType("text/html; charset=UTF-8").setBody(fixture));
            } else if ("https://i.zhaopin.com/login".equals(url)) {
                route.fulfill(new Route.FulfillOptions().setContentType("text/html; charset=UTF-8").setBody("<p>扫码登录</p>"));
            } else route.abort();
        });
    }

    @AfterEach void close() { page.close(); }

    @Test void liepinFillsBlankDutyWhilePreservingTheOtherEntriesAndRequiresConfirmation() {
        var workflow = openWorkflow(true);
        Input proposed = work("已核对的职责\n第二行");
        var preview = workflow.preview(List.of(proposed, proposed, project("另外的描述")));
        assertEquals("ready", preview.status(), preview.message());
        assertEquals(List.of(Action.UPDATE, Action.BLOCKED, Action.UPDATE), preview.changes().stream().map(Change::action).toList());
        assertEquals("", preview.changes().getFirst().before().entry().description());
        assertEquals("expired", workflow.save(preview.token(), 0).status());
        assertEquals("ready_to_save", workflow.stage(preview.token(), 0).status());
        assertEquals("既有平台分类", page.locator("#keep").inputValue());
        assertEquals(0, saves());
        assertEquals("expired", workflow.save(preview.token(), 2).status());
        assertEquals("verified", workflow.save(preview.token(), 0).status());
        var after = workflow.preview(List.of(proposed));
        assertEquals(Action.UNCHANGED, after.changes().getFirst().action());
        assertEquals(preview.existing().subList(1, 5), after.existing().subList(1, 5));
        assertEquals(1, saves());
    }

    @Test void zhilianExpandsAllAndCorrectsInternshipOnlyWithAnExplicitExistingTarget() {
        var workflow = openWorkflow(false);
        var draft = new Input(new Entry(Kind.INTERNSHIP, "隔离实验室", "AI产品实习生", "2025-01", "2025-03",
                "原实习正文", "", "", false), "", false);
        var initial = workflow.preview(List.of(draft));
        assertEquals("ready", initial.status(), initial.message());
        assertEquals(5, initial.existing().size());
        assertEquals(Action.BLOCKED, initial.changes().getFirst().action());
        var target = initial.existing().get(2);
        assertEquals(Kind.WORK, target.entry().kind());
        var preview = workflow.preview(List.of(new Input(draft.entry(), target.id(), false)));
        assertEquals(Action.UPDATE, preview.changes().getFirst().action());
        assertEquals("ready_to_save", workflow.stage(preview.token(), 0).status());
        assertTrue(page.locator(".job-exp-edit-internship input").isChecked());
        assertEquals("原实习正文", page.locator("textarea").inputValue());
        assertEquals(0, saves());
        assertEquals("verified", workflow.save(preview.token(), 0).status());
        var after = workflow.preview(List.of(draft));
        assertEquals(Action.UNCHANGED, after.changes().getFirst().action());
        assertEquals(target.id(), after.existing().get(2).id());
    }

    @Test void bothSitesCanUpdateAnExistingProjectDescription() {
        for (boolean liepin : List.of(true, false)) {
            var workflow = openWorkflow(liepin);
            var preview = workflow.preview(List.of(project("项目新描述")));
            assertEquals("ready", preview.status(), preview.message());
            assertEquals(Action.UPDATE, preview.changes().getFirst().action());
            assertEquals("ready_to_save", workflow.stage(preview.token(), 0).status());
            assertEquals(0, saves());
            assertEquals("verified", workflow.save(preview.token(), 0).status());
        }
    }

    @Test void cancelAndOtherFieldChangesNeverSubmit() {
        var workflow = openWorkflow(true);
        var plan = workflow.preview(List.of(work("待填写")));
        assertEquals("ready_to_save", workflow.stage(plan.token(), 0).status());
        assertEquals("cancelled", workflow.cancel(plan.token()).status());
        assertEquals(0, page.locator("textarea").count());
        assertEquals(0, saves());
        plan = workflow.preview(List.of(work("待填写")));
        assertEquals("ready_to_save", workflow.stage(plan.token(), 0).status());
        page.locator("#keep").fill("未经确认的变更");
        assertEquals("stale", workflow.save(plan.token(), 0).status());
        assertEquals(0, saves());
    }

    @Test void serverFailureAndReadbackMismatchHaveDifferentStates() {
        var workflow = openWorkflow(false);
        mode("fail");
        var plan = workflow.preview(List.of(project("待填写")));
        assertEquals("ready_to_save", workflow.stage(plan.token(), 0).status());
        assertEquals("save_failed", workflow.save(plan.token(), 0).status());
        assertEquals("expired", workflow.save(plan.token(), 0).status());
        page.locator(".project-exp-edit-btns-cancel").click();
        mode("mismatch");
        var retry = workflow.preview(List.of(project("待填写")));
        assertEquals("ready_to_save", workflow.stage(retry.token(), 0).status());
        assertEquals("readback_mismatch", workflow.save(retry.token(), 0).status());
        assertEquals(2, saves());
    }

    @Test void loginExpiryPreventsSubmissionAndUnknownProjectDatesAreBlocked() {
        var workflow = openWorkflow(false);
        var unknown = new Input(new Entry(Kind.PROJECT, "新增项目", "", "", "", "说明", "", "", false), "", false);
        var plan = workflow.preview(List.of(project("待填写"), unknown));
        assertEquals(Action.BLOCKED, plan.changes().get(1).action());
        assertEquals("ready_to_save", workflow.stage(plan.token(), 0).status());
        page.navigate("https://i.zhaopin.com/login");
        assertEquals("login_required", workflow.save(plan.token(), 0).status());
        assertEquals(0, saves());
    }

    private OnlineExperienceService.Workflow openWorkflow(boolean liepin) {
        String platform = liepin ? "liepin" : "zhilian";
        String url = liepin ? "https://c.liepin.com/resume/edit" : OnlineResumePortal.ZHILIAN_URL;
        page.navigate(url);
        var portal = new OnlineResumePortal(platform, platform, url, page);
        return new OnlineExperienceService.Workflow(() -> new RecruitingOnlineExperience(portal, liepin),
                liepin ? OnlineExperienceService::liepinDescriptionChanges : OnlineExperienceService::zhilianDescriptionChanges,
                platform, "已知表单");
    }

    private void mode(String value) { page.evaluate("value => localStorage.mode = value", value); }
    private int saves() { return ((Number) page.evaluate("() => Number(localStorage.saves || 0)")).intValue(); }
    private static Input work(String description) {
        return new Input(new Entry(Kind.WORK, "隔离科技", "AI产品经理", "2026-07", "至今", description, "", "", false), "", false);
    }
    private static Input project(String description) {
        return new Input(new Entry(Kind.PROJECT, "隔离项目", "", "2024-01", "2024-03", description, "", "", false), "", false);
    }
}
