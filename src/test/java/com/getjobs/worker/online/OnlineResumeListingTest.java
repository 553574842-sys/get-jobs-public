package com.getjobs.worker.online;

import com.getjobs.application.service.OnlineExperienceService.Kind;
import com.getjobs.application.service.OnlineExperienceService.Pause;
import com.microsoft.playwright.*;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

/** Published page structure rendered locally. All outgoing browser requests are intercepted. */
@EnabledIfEnvironmentVariable(named = "GETJOBS_BROWSER_TEST", matches = "1")
class OnlineResumeListingTest {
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

    @BeforeEach void setup() {
        page = browser.newPage();
        page.route("**/*", route -> route.fulfill(new Route.FulfillOptions().setContentType("text/html; charset=utf-8").setBody("<body>")));
    }

    @AfterEach void cleanup() { if (page != null) page.close(); }

    @Test void job51RequiresAnIdentifiableSelectedResumeBeforeReadingCards() {
        page.setContent("""
                <div class="moduleRight-top"><ul class="resumeOptions"><li>另一份</li><li class="active">当前中文简历</li></ul></div>
                <div class="workExperience_container">
                  <div class="workExperience_card">
                    <span class="workExperience_headerTitle">测试公司</span><span class="workExperience_name">产品实习生</span>
                    <span class="workType">实习</span><span class="workExperience_time">2024/9 - 2024/12</span>
                    <div class="workExperience_jobInfo">已经核对的职责</div>
                  </div>
                </div>
                <div id="ProjectExperience"><div class="projectContiner">
                  <div class="projectContent"><span class="projectNameDes">项目样例</span><span class="projectTimes">2025.01 - 至今</span>
                    <div class="projectDesDetail">描述原文</div>
                  </div>
                </div></div>
                """);
        var snapshot = OnlineResumeListing.job51(page);
        assertEquals("当前中文简历", snapshot.resumeLabel());
        assertEquals(List.of(Kind.INTERNSHIP, Kind.PROJECT), snapshot.entries().stream().map(row -> row.entry().kind()).toList());
        assertEquals("2024-09", snapshot.entries().getFirst().entry().start());
        assertEquals("", snapshot.entries().getLast().entry().role());
        assertEquals("至今", snapshot.entries().getLast().entry().end());
        assertEquals("描述原文", snapshot.entries().getLast().entry().description());
        page.locator(".resumeOptions").evaluate("el => el.remove()");
        assertEquals("choose_resume", assertThrows(Pause.class, () -> OnlineResumeListing.job51(page)).status());
    }

    @Test void liepinReadsDatesAndInternshipWithoutGuessingAnAmbiguousProjectRole() {
        page.setContent("""
                <div class="section--fixture">
                  <div class="sectionTitle--fixture">工作/实习经历</div>
                  <div class="listItemView--work">
                    <div class="workExpHeaderContent--work"><span class="itemTitle--work">甲公司</span><span class="itemTitleTime--work">2024/1 - 2024/3</span></div>
                    <div class="itemContentTitle--work">产品组 · 产品实习生<span class="itemContentWorkType--work">实习</span></div>
                    <p class="itemContentDuty--work">工作内容</p>
                  </div>
                  <div class="listItemView--work">
                    <div class="workExpHeaderContent--work"><span class="itemTitle--work">乙公司</span><span class="itemTitleTime--work">2024/4 - 至今</span></div>
                    <div class="itemContentTitle--work">尚未显示的全称...</div><p class="itemContentDuty--work">工作内容</p>
                  </div>
                </div>
                <div class="section--fixture">
                  <div class="sectionTitle--fixture">项目经历</div>
                  <div class="listItemView--project"><div class="projectExpHeaderContent--project">
                    <span class="itemTitle--project">独立项目</span><span class="itemTitleTime--project">2024/4 - 2024/9</span></div>
                    <div class="itemContentTitle--project">单个未区分类别的值</div><p class="itemContentDuty--project">项目原文</p>
                  </div>
                </div>
                """);
        var rows = OnlineResumeListing.liepin(page).entries();
        assertEquals(Kind.INTERNSHIP, rows.getFirst().entry().kind());
        assertEquals("产品实习生", rows.getFirst().entry().role());
        assertEquals("", rows.get(1).entry().role());
        assertEquals("", rows.getLast().entry().role());
        assertEquals("项目原文", rows.getLast().entry().description());
    }

    @Test void showsAuthenticationAndVerificationStatesForTheCorrectPortal() {
        var liepin = new OnlineResumePortal("liepin", "猎聘", OnlineResumePortal.LIEPIN_URL, page);
        assertEquals("editor_unverified", liepin.open().status());
        page.navigate("https://c.liepin.com/login/two-factor");
        assertEquals("verification_required", liepin.inspect().status());
        page.navigate("https://www.liepin.com/login");
        assertEquals("login_required", liepin.inspect().status());
        var zhilian = new OnlineResumePortal("zhilian", "智联招聘", OnlineResumePortal.ZHILIAN_URL, page);
        page.navigate("https://www.zhaopin.com/scan");
        assertEquals("login_required", zhilian.inspect().status());
        page.navigate("https://i.zhaopin.com/resume");
        assertEquals("editor_unverified", zhilian.inspect().status());
        page.navigate("https://example.test/");
        assertEquals("external_page", zhilian.inspect().status());
    }

    @Test void opensTheResumeCenterAgainIfLoginReturnedTo51jobHomepage() {
        var job51 = new OnlineResumePortal("51job", "51job", OnlineResumePortal.JOB51_URL, page);
        page.navigate("https://www.51job.com/");
        assertEquals("resume_open", job51.open().status());
        assertEquals(OnlineResumePortal.JOB51_URL, page.url());
    }
}
