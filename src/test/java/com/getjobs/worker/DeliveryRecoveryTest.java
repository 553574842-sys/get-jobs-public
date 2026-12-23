package com.getjobs.worker;

import com.getjobs.application.service.Job51Service;
import com.getjobs.application.service.LiepinService;
import com.getjobs.application.service.ZhilianService;
import com.getjobs.worker.job51.Job51;
import com.getjobs.worker.job51.Job51Config;
import com.getjobs.worker.liepin.Liepin;
import com.getjobs.worker.liepin.LiepinConfig;
import com.getjobs.worker.manager.PlaywrightManager;
import com.getjobs.worker.zhilian.ZhiLian;
import com.getjobs.worker.zhilian.ZhilianConfig;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Route;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "GETJOBS_BROWSER_TEST", matches = "1")
class DeliveryRecoveryTest {
    private Playwright playwright;
    private Browser browser;
    private Page page;

    @BeforeEach
    void open() {
        System.setProperty("playwright.cli.dir", Path.of("build/patchright-driver").toAbsolutePath().toString());
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true));
        page = browser.newPage();
        page.setDefaultTimeout(2000);
    }

    @AfterEach
    void close() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    private void serveFixture(String html) {
        page.route("**/*", route -> route.fulfill(new Route.FulfillOptions()
                .setContentType("text/html; charset=utf-8").setBody(html)));
    }

    @Test
    void zhilianMatchesSplitPageDetailsAndStopsAtResumeSelection() {
        serveFixture("""
                <div class="job-list-panel">
                  <div class="job-card job-card--active">
                    <a class="job-card__name" href="/jobdetail/CC01J01.htm">产品经理一</a>
                    <span class="job-card__company-name">公司一</span><span class="job-card__location">北京</span>
                  </div>
                  <div class="job-card" onclick="selectSecond(this)">
                    <a class="job-card__name" href="/jobdetail/CC02J02.htm">产品经理二</a>
                    <span class="job-card__company-name">公司二</span><span class="job-card__location">北京</span>
                  </div>
                </div>
                <div class="job-detail-summary">
                  <span class="job-detail-summary__title-text">产品经理一</span>
                  <span class="job-detail-summary__company-name">公司一</span>
                  <button onclick="applyJob(this)">立即投递</button>
                </div>
                <div class="a-job-apply-workflow" hidden>
                  <div class="a-job-apply-resume-selection-panel" hidden>请选择简历</div>
                </div>
                <script>
                  let second = false;
                  function selectSecond(card) {
                    document.querySelector('.job-card--active').classList.remove('job-card--active');
                    card.classList.add('job-card--active');
                    document.querySelector('.job-detail-summary button').innerText = '立即投递';
                    setTimeout(() => {
                      second = true;
                      document.querySelector('.job-detail-summary__title-text').innerText = '产品经理二';
                      document.querySelector('.job-detail-summary__company-name').innerText = '公司二';
                    }, 150);
                  }
                  function applyJob(button) {
                    if (!second) {
                      button.innerText = '已投递';
                    } else {
                      document.querySelector('.a-job-apply-workflow').hidden = false;
                      document.querySelector('.a-job-apply-resume-selection-panel').hidden = false;
                    }
                  }
                </script>
                """);
        var service = mock(ZhilianService.class);
        var worker = new ZhiLian(service);
        var config = new ZhilianConfig();
        config.setCityCode("530");
        config.setKeywords(List.of("产品经理"));
        worker.setPage(page);
        worker.setConfig(config);
        var messages = new ArrayList<String>();
        worker.setProgressCallback((message, current, total) -> messages.add(message));
        worker.prepare();

        assertEquals(1, worker.execute());
        assertTrue(page.url().contains("/jobs/?jl=530&kw="));
        verify(service).markDeliveredByJobId("CC01J01");
        verify(service, never()).markDeliveredByJobId("CC02J02");
        assertTrue(messages.stream().anyMatch(message -> message.contains("需要手动处理")));
    }

    @Test
    void liepinReopensOnlyItsClosedTab() {
        var context = browser.newContext();
        var existingTab = context.newPage();
        context.route("**/*", route -> route.fulfill(new Route.FulfillOptions()
                .setContentType("text/html").setBody("<div id='header-quick-menu-user-info'></div>")));
        var closedTab = context.newPage();
        closedTab.close();
        var manager = new PlaywrightManager();
        ReflectionTestUtils.setField(manager, "context", context);
        ReflectionTestUtils.setField(manager, "liepinPage", closedTab);

        var replacement = manager.ensureLiepinPage();

        assertNotSame(closedTab, replacement);
        assertFalse(replacement.isClosed());
        assertFalse(existingTab.isClosed());
        assertTrue(manager.isLoggedIn("liepin"));
        assertSame(replacement, manager.ensureLiepinPage());
    }

    @Test
    void liepinDoesNotTreatAnEmptyOrErrorPageAsLoggedIn() {
        page.setContent("<h1>页面暂时不可用</h1>");
        var manager = new PlaywrightManager();
        ReflectionTestUtils.setField(manager, "liepinPage", page);
        assertFalse((boolean) ReflectionTestUtils.invokeMethod(manager, "checkIfLiepinLoggedIn"));
    }

    @Test
    void liepinLoggedInHeaderTakesPriorityOverUnrelatedLoginLinks() {
        page.setContent("<div id='header-quick-menu-user-info'>个人中心</div><a href='/login'>企业登录</a>");
        var manager = new PlaywrightManager();
        ReflectionTestUtils.setField(manager, "liepinPage", page);
        assertTrue((boolean) ReflectionTestUtils.invokeMethod(manager, "checkIfLiepinLoggedIn"));
        assertEquals("about:blank", page.url());
    }

    @Test
    void liepinBackgroundLoginCheckDoesNotNavigateToQrLogin() {
        page.setContent("<a id='header-quick-menu-login' href='/login'>登录/注册</a>");
        var manager = new PlaywrightManager();
        ReflectionTestUtils.setField(manager, "liepinPage", page);
        assertFalse((boolean) ReflectionTestUtils.invokeMethod(manager, "checkIfLiepinLoggedIn"));
        assertEquals("about:blank", page.url());
        manager.destroy();
    }

    @Test
    void logoutClearsOnlySelectedPlatformWithoutSigningOutOtherSites() {
        var context = browser.newContext();
        context.addCookies(List.of(new com.microsoft.playwright.options.Cookie("session", "hunter").setDomain(".liepin.com").setPath("/"),
                new com.microsoft.playwright.options.Cookie("session", "boss").setDomain(".zhipin.com").setPath("/"),
                new com.microsoft.playwright.options.Cookie("session", "job51").setDomain(".51job.com").setPath("/")));
        var manager = new PlaywrightManager();
        ReflectionTestUtils.setField(manager, "context", context);
        manager.clearLiepinCookies();
        var remaining = context.cookies();
        assertEquals(2, remaining.size());
        assertTrue(remaining.stream().noneMatch(cookie -> cookie.domain.endsWith("liepin.com")));
        assertTrue(remaining.stream().anyMatch(cookie -> cookie.value.equals("boss")));
        assertTrue(remaining.stream().anyMatch(cookie -> cookie.value.equals("job51")));
        manager.destroy();
    }

    @Test
    void liepinSmsChallengeStopsBeforeAnotherChat() {
        serveFixture("""
                <div class="jobCardPcContainer" style="height:40px">
                  <button onclick="document.querySelector('#smsCode').hidden=false">聊一聊</button>
                </div>
                <div class="jobCardPcContainer" style="height:40px">
                  <button onclick="document.body.dataset.second='clicked'">聊一聊</button>
                </div>
                <input id="smsCode" hidden>
                """);
        var service = mock(LiepinService.class);
        var worker = new Liepin();
        ReflectionTestUtils.setField(worker, "liepinService", service);
        page.onRequest(request -> {
            if (!request.url().contains("/zhaopin/")) return;
            @SuppressWarnings("unchecked")
            var jobs = (List<com.getjobs.application.entity.LiepinEntity>) ReflectionTestUtils.getField(worker, "lastApiEntities");
            jobs.clear();
            for (long id = 1; id <= 2; id++) {
                var job = new com.getjobs.application.entity.LiepinEntity();
                job.setJobId(id); job.setJobTitle("产品经理"); job.setCompName("测试公司");
                jobs.add(job);
            }
        });
        var config = new LiepinConfig();
        config.setKeywords(List.of("产品经理"));
        worker.setConfig(config);
        worker.setPage(page);
        var messages = new ArrayList<String>();
        worker.setProgressCallback((message, current, total) -> messages.add(message));

        assertEquals(0, worker.execute());
        assertTrue(page.locator("#smsCode").isVisible());
        assertNull(page.locator("body").getAttribute("data-second"));
        assertTrue(messages.stream().anyMatch(message -> message.contains("短信验证")));
        verify(service, never()).markDelivered(anyLong());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void job51UsesReceiptAndDoesNotCountCheckedBoxes(boolean confirmed) {
        String result = confirmed
                ? "<div class='el-dialog__body'>投递成功1个，其中未投递1个</div>"
                : "<p>访问验证</p>";
        serveFixture("""
                <div class="ick sel-yes" hidden></div>
                <div class="ick" hidden></div>
                <div class="ick" style="height:20px" onclick="this.classList.toggle('sel-yes')"></div>
                <div class="ick" style="height:20px" onclick="this.classList.toggle('sel-yes')"></div>
                <div class="ick sel-no" style="height:20px"></div>
                <button class="all_apply" onclick="document.querySelector('#outcome').hidden=false">一键投递</button>
                <div id="outcome" hidden>%s</div>
                """.formatted(result));
        var config = new Job51Config();
        config.setKeywords(List.of("产品经理"));
        config.setJobArea(List.of("010000"));
        config.setSalary(List.of());
        var worker = new Job51(mock(Job51Service.class));
        worker.setConfig(config);
        worker.setPage(page);
        worker.prepare();

        assertEquals(confirmed ? 1 : 0, worker.execute());
        assertEquals(2, page.locator(".ick.sel-yes:visible").count());
    }
}
