package com.getjobs.worker;

import com.getjobs.application.service.Job51Service;
import com.getjobs.application.service.ZhilianService;
import com.getjobs.worker.job51.Job51;
import com.getjobs.worker.job51.Job51Config;
import com.getjobs.worker.zhilian.ZhiLian;
import com.getjobs.worker.zhilian.ZhilianConfig;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "GETJOBS_BROWSER_TEST", matches = "1")
class RecruitmentLayoutTest {
    private Playwright playwright;
    private Browser browser;
    private Page page;

    @BeforeEach void open() {
        System.setProperty("playwright.cli.dir", Path.of("build/patchright-driver").toAbsolutePath().toString());
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true));
        page = browser.newPage();
        page.setDefaultTimeout(3000);
    }
    @AfterEach void close() { if (browser != null) browser.close(); if (playwright != null) playwright.close(); }

    @Test void liepinDoesNotWaitForUnrelatedResourcesBeforeReadingTheJobList() {
        page.route("**/*", route -> {
            if (route.request().url().endsWith("never.png")) return;
            route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("""
                    <div class="job-card-pc-container">AI产品经理</div><img src="/never.png">
                    """));
        });
        var worker = new com.getjobs.worker.liepin.Liepin();
        worker.setPage(page);
        var config = new com.getjobs.worker.liepin.LiepinConfig(); config.setCityCode("010");
        config.setKeywords(List.of("AI产品经理")); worker.setConfig(config);
        worker.setShouldStopCallback(() -> true);
        long start = System.nanoTime();
        assertFalse((boolean) ReflectionTestUtils.invokeMethod(worker, "submit", "AI产品经理"));
        assertTrue(java.time.Duration.ofNanos(System.nanoTime() - start).toMillis() < 5000);
        assertEquals(1, page.locator(".job-card-pc-container").count());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void liepinSplitViewVerifiesSelectedCompanyAndRequiresSendingReceipt(boolean confirmed) {
        page.setContent("""
                <div id="pending-list"><div class="job-list-item"><div class="search-job-card job-card-pc-container"
                  data-tlg-ext='%7B%22jobId%22%3A%2286318033%22%7D' onclick="selectJob()">
                  <span class="search-job-card-name-text">AI产品经理</span>
                  <span class="search-job-card-comp-name">公司二</span>
                </div></div></div>
                <section><h1>AI产品经理</h1><span id="company">公司一</span>
                  <button onclick="document.querySelector('#chat').hidden=false">聊一聊</button></section>
                <div id="chat" hidden><div class="__im_basic__header-wrap">招聘经理</div>RECEIPT</div>
                <script>
                  setTimeout(()=>document.querySelector('#pending-list').id='lp-search-job-list',150);
                  function selectJob(){setTimeout(()=>document.querySelector('#company').textContent='公司二',150)}
                </script>
                """.replace("RECEIPT", confirmed ? "<p>简历已发送</p>" : "<p>正在建立聊天</p>"));
        var service = mock(com.getjobs.application.service.LiepinService.class);
        var worker = new com.getjobs.worker.liepin.Liepin();
        ReflectionTestUtils.setField(worker, "liepinService", service);
        worker.setPage(page);
        var config = new com.getjobs.worker.liepin.LiepinConfig();
        config.setKeywords(List.of("AI产品经理"));
        worker.setConfig(config);
        var job = new com.getjobs.application.entity.LiepinEntity();
        job.setJobId(86318033L); job.setJobTitle("AI产品经理"); job.setCompName("公司二");
        ReflectionTestUtils.setField(worker, "lastApiEntities", new java.util.ArrayList<>(List.of(job)));
        var messages = new java.util.ArrayList<String>();
        worker.setProgressCallback((message, current, total) -> messages.add(message));

        assertEquals(confirmed, (boolean) ReflectionTestUtils.invokeMethod(worker, "submitJob"));
        assertTrue(page.locator("#chat").isVisible());
        assertEquals("公司二", page.locator("#company").innerText());
        if (confirmed) verify(service).markDelivered(86318033L);
        else {
            verify(service, never()).markDelivered(anyLong());
            assertTrue(messages.stream().anyMatch(message -> message.contains("尚未取得明确发送回执")));
        }
    }

    @Test void liepinGreetingReceiptBelongsToCurrentJobAndIgnoresOldContacts() {
        page.setContent("""
                <div id="lp-search-job-list"><p>AI产品经理</p><p>公司二</p></div>
                <div id="chat-wrapper"><div id="conversation"><h3>AI产品经理</h3><p id="current-company">公司一</p>
                  <p>希望能进一步了解该职位。</p><span>未读</span><button class="im-ui-basic-send-btn">发送</button></div>
                <aside><h3>我的沟通</h3><p>公司二</p><p>AI产品经理</p><p>希望能进一步了解该职位。</p><span>已读</span></aside></div>
                """);
        var worker = new com.getjobs.worker.liepin.Liepin();
        worker.setPage(page);
        assertFalse((boolean) ReflectionTestUtils.invokeMethod(worker, "hasConfirmedCurrentGreeting", "AI产品经理", "公司二"));
        page.locator("#current-company").evaluate("el => el.textContent='公司二'");
        assertTrue((boolean) ReflectionTestUtils.invokeMethod(worker, "hasConfirmedCurrentGreeting", "AI产品经理", "公司二"));
    }

    @Test void job51SubmitsIndividualCardsAndSkipsRecommendationsAndPreviouslyAppliedJobs() {
        page.setContent("""
                <div class="joblist-item"><div class="joblist-item-job" sensorsdata='{"jobId":"101","jobSalary":"1-2万","jobArea":"北京"}'>
                  <span class="jname">AI产品经理</span><span class="cname">公司一</span>
                  <button class="btn apply" onclick="this.textContent='已投递'">投递</button>
                </div></div>
                <div class="joblist-item"><div class="joblist-item-job" sensorsdata='{"jobId":"102"}'>
                  <span class="jname">AI智能体产品经理</span><span class="cname">公司二</span><button class="btn apply">已投递</button>
                </div></div>
                <div class="joblist-item"><div class="joblist-item-job" sensorsdata='{"jobId":"103"}'>
                  <span class="jname">Regulatory Affairs Manager</span><span class="cname">公司三</span>
                  <button class="btn apply" onclick="document.body.dataset.unrelated='applied'">投递</button>
                </div></div>
                """);
        var service = mock(Job51Service.class);
        var worker = new Job51(service);
        var config = new Job51Config(); config.setKeywords(List.of("ai产品经理"));
        worker.setPage(page); worker.setConfig(config); worker.prepare();
        assertTrue((boolean) ReflectionTestUtils.invokeMethod(worker, "deliverCurrentPage"));
        assertEquals(1, ReflectionTestUtils.getField(worker, "confirmedDeliveries"));
        verify(service).markDelivered(101L); verify(service).markDelivered(102L); verify(service, never()).markDelivered(103L);
        assertNull(page.locator("body").getAttribute("data-unrelated"));
    }

    @Test void job51ClosesTheNewSuccessPopupAndContinuesToTheNextApplication() {
        page.setContent("""
                <div class="joblist-item"><div class="joblist-item-job" sensorsdata='{"jobId":"201"}'>
                  <span class="jname">AI产品经理</span><span class="cname">公司一</span>
                  <button class="apply" onclick="apply(this)">投递</button></div></div>
                <div class="joblist-item"><div class="joblist-item-job" sensorsdata='{"jobId":"202"}'>
                  <span class="jname">AI产品经理</span><span class="cname">公司二</span>
                  <button class="apply" onclick="apply(this)">投递</button></div></div>
                <div class="el-dialog" hidden><button class="el-dialog__headerbtn">旧弹窗</button></div>
                <div class="van-popup success-popup" role="dialog" hidden>
                  <img class="close-button" role="button" style="width:20px;height:20px" onclick="this.parentElement.hidden=true">
                  <div class="success-wrapper">投递成功 微信扫一扫与HR沟通</div>
                </div>
                <script>function apply(button) { button.textContent='已投递';
                  document.querySelector('.success-popup').hidden=false; }</script>
                """);
        var service = mock(Job51Service.class); var worker = new Job51(service);
        var config = new Job51Config(); config.setKeywords(List.of("ai产品经理"));
        worker.setPage(page); worker.setConfig(config); worker.prepare();
        assertTrue((boolean) ReflectionTestUtils.invokeMethod(worker, "deliverCurrentPage"));
        assertEquals(2, ReflectionTestUtils.getField(worker, "confirmedDeliveries"));
        verify(service).markDelivered(201L); verify(service).markDelivered(202L);
        assertTrue(page.locator(".success-popup").isHidden());
    }

    @Test void job51PrefersSingleApplicationsWhenCheckboxesAreVisibleAfterPagination() {
        page.setContent("""
                <button class="all_apply" onclick="document.body.dataset.batch='clicked'">一键投递</button>
                <div class="joblist-item"><div class="joblist-item-job" sensorsdata='{"jobId":"301"}'>
                  <div class="ick" style="height:20px"></div><span class="jname">AI产品经理</span><span class="cname">公司一</span>
                  <button class="apply" onclick="this.textContent='已申请';this.disabled=true">投递</button></div></div>
                <div class="joblist-item"><div class="joblist-item-job" sensorsdata='{"jobId":"302"}'>
                  <div class="ick sel-no" style="height:20px"></div><span class="jname">AI产品经理</span><span class="cname">公司二</span>
                  <button class="apply" disabled>已申请</button></div></div>
                """);
        var service = mock(Job51Service.class); var worker = new Job51(service);
        var config = new Job51Config(); config.setKeywords(List.of("ai产品经理"));
        worker.setPage(page); worker.setConfig(config); worker.prepare();
        assertTrue((boolean) ReflectionTestUtils.invokeMethod(worker, "deliverCurrentPage"));
        assertEquals(1, ReflectionTestUtils.getField(worker, "confirmedDeliveries"));
        verify(service).markDelivered(301L); verify(service).markDelivered(302L);
        assertNull(page.locator("body").getAttribute("data-batch"));
    }

    @Test void job51DoesNotCountAZeroSuccessReceipt() {
        page.setContent("""
                <div class="joblist-item"><div class="joblist-item-job" sensorsdata='{"jobId":"303"}'>
                  <span class="jname">AI产品经理</span><span class="cname">公司一</span>
                  <button class="apply" onclick="document.querySelector('[role=dialog]').hidden=false">投递</button>
                </div></div><div role="dialog" hidden>投递成功0个，其中未投递1个</div>
                """);
        var service = mock(Job51Service.class); var worker = new Job51(service);
        var config = new Job51Config(); config.setKeywords(List.of("ai产品经理"));
        worker.setPage(page); worker.setConfig(config); worker.prepare();
        assertFalse((boolean) ReflectionTestUtils.invokeMethod(worker, "deliverCurrentPage"));
        assertEquals(0, ReflectionTestUtils.getField(worker, "confirmedDeliveries"));
        verify(service, never()).markDelivered(anyLong());
    }

    @Test void job51DoesNotConfirmAnUnknownDialog() {
        page.setContent("""
                <div role="dialog">投递成功 <button onclick="document.body.dataset.confirmed='yes'">确定</button></div>
                """);
        var worker = new Job51(mock(Job51Service.class)); worker.setPage(page);
        assertFalse((boolean) ReflectionTestUtils.invokeMethod(worker, "closeConfirmedReceipt", page.locator("[role=dialog]")));
        assertNull(page.locator("body").getAttribute("data-confirmed"));
    }

    @Test void job51ClosesAConfirmedDialogWithBothStandardAndCustomCloseControls() {
        page.setContent("""
                <div role="dialog" class="el-dialog">
                  <button class="el-dialog__headerbtn" onclick="this.parentElement.hidden=true">关闭</button>
                  <div class="el-dialog__body"><img class="close-button" role="button" style="width:20px;height:20px"
                    onclick="document.body.dataset.custom='clicked';this.closest('[role=dialog]').hidden=true">投递成功</div>
                </div>
                """);
        var worker = new Job51(mock(Job51Service.class)); worker.setPage(page);
        assertTrue((boolean) ReflectionTestUtils.invokeMethod(worker, "closeConfirmedReceipt", page.locator(".el-dialog__body")));
        assertEquals("clicked", page.locator("body").getAttribute("data-custom"));
        assertTrue(page.locator("[role=dialog]").isHidden());
    }

    @Test void job51RetriesOnlyTheConfirmedReceiptCloseWithoutResubmitting() {
        page.setContent("""
                <div role="dialog" class="el-dialog"><button class="el-dialog__headerbtn"
                  onclick="window.closes=(window.closes||0)+1;if(window.closes===2)this.parentElement.hidden=true">关闭</button>
                  <div class="el-dialog__body">投递成功</div></div>
                <button id="apply" onclick="document.body.dataset.applied='yes'">投递</button>
                """);
        var worker = new Job51(mock(Job51Service.class)); worker.setPage(page);
        assertTrue((boolean)ReflectionTestUtils.invokeMethod(worker,"closeConfirmedReceipt",page.locator(".el-dialog__body")));
        assertEquals(2, ((Number)page.evaluate("window.closes")).intValue());
        assertNull(page.locator("body").getAttribute("data-applied"));
    }

    @Test void job51PaginationWaitsForTheNextListAndStopsAtDisabledNextButton() {
        page.setContent("""
                <div class="joblist-item-job" sensorsdata='{"jobId":"101"}'></div>
                <button class="btn-next" onclick="setTimeout(()=>document.querySelector('[sensorsdata]').setAttribute('sensorsdata',JSON.stringify({jobId:102})),100)"></button>
                """);
        var worker = new Job51(mock(Job51Service.class)); worker.setPage(page);
        assertTrue((boolean) ReflectionTestUtils.invokeMethod(worker, "jumpToPage", 2));
        assertTrue(page.locator("[sensorsdata]").getAttribute("sensorsdata").contains("102"));
        page.locator("button").evaluate("button => button.disabled=true");
        assertFalse((boolean) ReflectionTestUtils.invokeMethod(worker, "jumpToPage", 3));
    }

    @Test void zhilianUsesVerifiedDetailLinkWhenCardsHaveNoAnchors() {
        page.setContent("""
                <div class="job-list-panel"><div class="job-card job-card--active">
                  <div class="job-card__title-clamp"><span class="vue-clamp__text">AI智能体产品经理</span></div>
                  <a class="job-card__company-name">公司一</a><span class="job-card__location">北京</span>
                </div></div>
                <div class="job-detail-summary"><span class="job-detail-summary__title-text">AI智能体产品经理</span>
                  <span class="job-detail-summary__company-name">公司一</span><button onclick="this.textContent='已投递'">立即投递</button>
                </div>
                <a class="job-detail-view-more" href="https://www.zhaopin.com/jobdetail/CC01J01.htm">查看更多职位信息</a>
                """);
        var service = mock(ZhilianService.class); var worker = new ZhiLian(service);
        var config = new ZhilianConfig(); config.setKeywords(List.of("ai产品经理"));
        worker.setConfig(config); worker.setPage(page); worker.prepare();
        ReflectionTestUtils.invokeMethod(worker, "deliverSplitSearch");
        verify(service).markDeliveredByJobId("CC01J01");
        assertEquals("已投递", page.locator("button").innerText());
        assertEquals(1, ((List<?>) ReflectionTestUtils.getField(worker, "resultList")).size());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"公司一,CC01J01,true", "公司二,CC01J01,false", "公司一,CC02J02,false"})
    void zhilianChecksThePostingCompanyAndJobIdForClientCompanyJobs(String employer, String detailId, boolean matches) {
        page.setContent("""
                <div class="job-list-panel"><div class="job-card job-card--active">
                  <div class="job-card__title-clamp"><span class="vue-clamp__text">AI产品经理</span></div>
                  <span class="job-card__company-name">公司一</span><span class="job-card__location">北京</span>
                </div></div>
                <div class="job-detail-modules"><section class="job-detail-summary">
                  <span class="job-detail-summary__title-text">AI产品经理</span>
                  <span class="job-detail-summary__company-name">客户公司：某大型公司</span>
                  <button onclick="this.textContent='已投递'">立即投递</button>
                </section><div class="job-company-info"><a class="job-company-info__name">%s</a></div>
                <a class="job-detail-view-more" href="https://www.zhaopin.com/jobdetail/%s.htm">查看更多职位信息</a></div>
                """.formatted(employer, detailId));
        var service = mock(ZhilianService.class); var worker = new ZhiLian(service);
        var config = new ZhilianConfig(); config.setKeywords(List.of("ai产品经理"));
        worker.setPage(page); worker.setConfig(config); worker.prepare();
        var job = new com.getjobs.application.entity.ZhilianJobDataEntity();
        job.setJobId("CC01J01"); job.setJobTitle("AI产品经理"); job.setCompanyName("公司一");
        var summary = page.locator(".job-detail-summary");
        assertEquals(matches, (boolean) ReflectionTestUtils.invokeMethod(worker, "selectSplitCard",
                page.locator(".job-card"), summary, summary.locator("button"), job));
        assertEquals("立即投递", summary.locator("button").innerText());
        verify(service, never()).markDeliveredByJobId(anyString());
    }

    @Test void zhilianReadsFullAccessibleTitleRatherThanTheClippedDisplay() {
        String fullTitle = "AI产品经理/提示词工程师/知识运营工程师/大赛运营/（2026年应届）";
        page.setContent("""
                <div class="job-list-panel"><div class="job-card job-card--active">
                  <div class="job-card__title-clamp"><span class="vue-clamp__text" aria-label="%s">AI产品经理/提示词工程师/知识运营工程师/大赛运营/（2026年应…</span></div>
                  <span class="job-card__company-name">首信云技术有限公司</span><span class="job-card__location">北京</span>
                </div></div><div class="job-detail-summary">
                  <span class="job-detail-summary__title-text">%s</span><span class="job-detail-summary__company-name">首信云技术有限公司</span>
                  <button onclick="this.textContent='已投递'">立即投递</button></div>
                <a class="job-detail-view-more" href="/jobdetail/CC03J03.htm">查看更多职位信息</a>
                """.formatted(fullTitle, fullTitle));
        var service = mock(ZhilianService.class); var worker = new ZhiLian(service);
        var config = new ZhilianConfig(); config.setKeywords(List.of("ai产品经理"));
        worker.setPage(page); worker.setConfig(config); worker.prepare();
        ReflectionTestUtils.invokeMethod(worker, "deliverSplitSearch");
        verify(service).markDeliveredByJobId("CC03J03");
        verify(service).insertJob(argThat(job -> fullTitle.equals(job.getJobTitle())));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void liepinValidatesDetailJobIdForAnonymousClients(boolean matchingId) {
        page.setContent("""
                <div id="lp-search-job-list"><div class="job-list-item is-selected">
                  <div class="search-job-card job-card-pc-container" data-tlg-ext='%7B%22jobId%22%3A%2286318033%22%7D'>
                    <span class="search-job-card-name-text">AI产品经理</span><span class="search-job-card-comp-name">某北京互联网公司</span>
                  </div></div></div>
                <div class="search-job-detail-card" data-job-id="DETAIL_ID" data-status="ready"><h2>AI产品经理</h2>
                  <p>猎头顾问·招聘服务公司</p><button onclick="document.querySelector('#chat').hidden=false;document.body.dataset.clicked='yes'">聊一聊</button></div>
                <div id="chat" hidden><div class="__im_basic__header-wrap">招聘经理</div><p>简历已发送</p></div>
                """.replace("DETAIL_ID", matchingId ? "86318033" : "86318034"));
        var service = mock(com.getjobs.application.service.LiepinService.class);
        var worker = new com.getjobs.worker.liepin.Liepin();
        ReflectionTestUtils.setField(worker, "liepinService", service); worker.setPage(page);
        var config = new com.getjobs.worker.liepin.LiepinConfig(); config.setKeywords(List.of("AI产品经理")); worker.setConfig(config);
        var job = new com.getjobs.application.entity.LiepinEntity();
        job.setJobId(86318033L); job.setJobTitle("AI产品经理"); job.setCompName("某北京互联网公司");
        ReflectionTestUtils.setField(worker, "lastApiEntities", new java.util.ArrayList<>(List.of(job)));
        assertEquals(matchingId, (boolean) ReflectionTestUtils.invokeMethod(worker, "submitJob"));
        if (matchingId) verify(service).markDelivered(86318033L);
        else { verify(service, never()).markDelivered(anyLong()); assertNull(page.locator("body").getAttribute("data-clicked")); }
    }

    @Test void zhilianSelectsOnlyTheRequestedAttachmentWithoutChangingDefault() {
        page.setContent("""
                <div class="a-job-apply-workflow"><div class="a-attachment-select">
                  <div class="a-attachment-select__item is-active"><p class="attachment-name">在线简历</p></div>
                  <div class="a-attachment-select__item" onclick="document.querySelector('.is-active').classList.remove('is-active');this.classList.add('is-active')">
                    <p class="attachment-name">测试候选人_AI产品经理.pdf</p></div>
                  <p class="a-attachment-select__action-btn__default" onclick="document.body.dataset.defaultChanged='yes'">每次默认发送</p>
                  <a class="a-attachment-select__action-btn__delivery" onclick="document.body.dataset.sent=document.querySelector('.is-active .attachment-name').textContent">投递简历</a>
                </div></div>
                """);
        var worker = new ZhiLian(mock(ZhilianService.class)); worker.setPage(page);
        worker.setPreferredResumeName("测试候选人_AI产品经理.pdf");
        assertTrue((boolean) ReflectionTestUtils.invokeMethod(worker, "submitSelectedResume", page.locator(".a-job-apply-workflow")));
        assertEquals("测试候选人_AI产品经理.pdf", page.locator("body").getAttribute("data-sent"));
        assertNull(page.locator("body").getAttribute("data-default-changed"));
    }

    @Test void zhilianDistinguishesTheApplyButtonFromAnExistingConversationButton() {
        page.setContent("""
                <div class="job-list-panel"><div class="job-card job-card--active">
                  <a class="job-card__name" href="/jobdetail/CC04J04.htm">AI产品经理</a>
                  <span class="job-card__company-name">公司四</span></div></div>
                <div class="job-detail-summary"><span class="job-detail-summary__title-text">AI产品经理</span>
                  <span class="job-detail-summary__company-name">公司四</span>
                  <button class="job-detail-summary__prechat" onclick="document.body.dataset.prechat='clicked'">继续沟通</button>
                  <button class="job-detail-summary__apply" onclick="this.textContent='已投递'">立即投递</button>
                </div><a class="job-detail-view-more" href="/jobdetail/CC04J04.htm">查看更多职位信息</a>
                """);
        var service = mock(ZhilianService.class); var worker = new ZhiLian(service);
        var config = new ZhilianConfig(); config.setKeywords(List.of("ai产品经理"));
        worker.setPage(page); worker.setConfig(config); worker.prepare();
        ReflectionTestUtils.invokeMethod(worker, "deliverSplitSearch");
        verify(service).markDeliveredByJobId("CC04J04");
        assertNull(page.locator("body").getAttribute("data-prechat"));
    }

    @Test void zhilianCountsThePrimaryAppliedStateTransitionToContinueChat() {
        page.setContent("""
                <div class="job-list-panel"><div class="job-card job-card--active">
                  <a class="job-card__name" href="/jobdetail/CC05J05.htm">AI产品经理</a>
                  <span class="job-card__company-name">公司五</span></div></div>
                <div class="job-detail-summary"><span class="job-detail-summary__title-text">AI产品经理</span>
                  <span class="job-detail-summary__company-name">公司五</span>
                  <button class="job-detail-summary__apply" onclick="this.textContent='继续沟通'">立即投递</button>
                </div><a class="job-detail-view-more" href="/jobdetail/CC05J05.htm">查看更多职位信息</a>
                """);
        var service = mock(ZhilianService.class); var worker = new ZhiLian(service);
        var config = new ZhilianConfig(); config.setKeywords(List.of("ai产品经理"));
        worker.setPage(page); worker.setConfig(config); worker.prepare();
        ReflectionTestUtils.invokeMethod(worker,"deliverSplitSearch");
        verify(service).markDeliveredByJobId("CC05J05");
        assertNull(worker.getStopReason());
    }

    @Test void liepinCanReopenAnEstablishedChatWithoutSendingAnotherGreeting() {
        page.setContent("""
                <div id="lp-search-job-list"><div class="search-job-card job-card-pc-container"
                  data-tlg-ext='%7B%22jobId%22%3A%228003%22%7D'><span class="search-job-card-name-text">AI产品经理</span>
                  <span class="search-job-card-comp-name">匿名客户</span></div></div>
                <div class="search-job-detail-card" data-job-id="8003" data-status="ready"><h2>AI产品经理</h2>
                  <button onclick="openChat(this)">聊一聊</button></div>
                <div id="drawer" hidden><button class="ant-im-drawer-close" onclick="this.parentElement.hidden=true">Close</button><p>简历已发送</p></div>
                <script>function openChat(button){if(button.textContent==='聊一聊'){
                  document.body.dataset.greetings='1';button.textContent='继续聊';
                }else{document.querySelector('#drawer').hidden=false;}}</script>
                """);
        var service = mock(com.getjobs.application.service.LiepinService.class);
        var worker = new com.getjobs.worker.liepin.Liepin(); ReflectionTestUtils.setField(worker,"liepinService",service);
        worker.setPage(page);var config=new com.getjobs.worker.liepin.LiepinConfig();config.setKeywords(List.of("AI产品经理"));worker.setConfig(config);
        var job=new com.getjobs.application.entity.LiepinEntity();job.setJobId(8003L);job.setJobTitle("AI产品经理");job.setCompName("匿名客户");
        ReflectionTestUtils.setField(worker,"lastApiEntities",new java.util.ArrayList<>(List.of(job)));
        assertTrue((boolean)ReflectionTestUtils.invokeMethod(worker,"submitJob"));
        verify(service).markDelivered(8003L);
        assertEquals("1",page.locator("body").getAttribute("data-greetings"));
    }

    @Test void liepinClosesTheNewChatDrawerBeforeSelectingTheNextJob() {
        page.setContent("""
                <div id="lp-search-job-list">
                  <div class="job-card-pc-container search-job-card" data-tlg-ext='%7B%22jobId%22%3A%228001%22%7D' onclick="selectJob('8001','AI产品经理一')">
                    <span class="search-job-card-name-text">AI产品经理一</span><span class="search-job-card-comp-name">匿名客户</span></div>
                  <div class="job-card-pc-container search-job-card" data-tlg-ext='%7B%22jobId%22%3A%228002%22%7D' onclick="selectJob('8002','AI产品经理二')">
                    <span class="search-job-card-name-text">AI产品经理二</span><span class="search-job-card-comp-name">匿名客户</span></div>
                </div><div class="search-job-detail-card" data-job-id="8001" data-status="ready"><h2>AI产品经理一</h2>
                  <button onclick="document.querySelector('#drawer').hidden=false">聊一聊</button></div>
                <div id="drawer" hidden style="position:fixed;inset:0;z-index:100;background:white">
                  <button class="ant-im-drawer-close" onclick="this.parentElement.hidden=true">Close</button>
                  <button class="im-ui-basic-send-btn">发送</button><p>简历已发送</p>
                </div><script>function selectJob(id,title){const detail=document.querySelector('.search-job-detail-card');
                  detail.dataset.jobId=id;detail.querySelector('h2').textContent=title}</script>
                """);
        var service = mock(com.getjobs.application.service.LiepinService.class);
        var worker = new com.getjobs.worker.liepin.Liepin(); ReflectionTestUtils.setField(worker, "liepinService", service);
        worker.setPage(page); var config = new com.getjobs.worker.liepin.LiepinConfig();
        config.setKeywords(List.of("AI产品经理")); worker.setConfig(config);
        var jobs = new java.util.ArrayList<com.getjobs.application.entity.LiepinEntity>();
        for (int n=1;n<=2;n++) {var job=new com.getjobs.application.entity.LiepinEntity();
          job.setJobId(8000L+n);job.setJobTitle("AI产品经理"+(n==1?"一":"二"));job.setCompName("匿名客户");jobs.add(job);}
        ReflectionTestUtils.setField(worker,"lastApiEntities",jobs);
        assertTrue((boolean) ReflectionTestUtils.invokeMethod(worker,"submitJob"));
        verify(service).markDelivered(8001L); verify(service).markDelivered(8002L);
        assertTrue(page.locator("#drawer").isHidden());
    }

    @Test void liepinRetriesOnlyTheCloseControlAfterAnUnresponsiveClick() {
        page.setContent("""
                <div id="drawer"><p>简历已发送</p><button class="ant-im-drawer-close"
                  onclick="const n=+(this.dataset.clicks||0)+1;this.dataset.clicks=n;if(n===2)this.parentElement.hidden=true">Close</button></div>
                <button id="greet" onclick="document.body.dataset.greetings='unexpected'">聊一聊</button>
                """);
        var worker = new com.getjobs.worker.liepin.Liepin(); worker.setPage(page);
        assertTrue((boolean) ReflectionTestUtils.invokeMethod(worker, "closeConfirmedChat"));
        assertTrue(page.locator("#drawer").isHidden());
        assertEquals("2", page.locator(".ant-im-drawer-close").getAttribute("data-clicks"));
        assertNull(page.locator("body").getAttribute("data-greetings"));
    }

    @Test void zhilianStopsWhenTheRequestedAttachmentIsAbsent() {
        page.setContent("""
                <div class="a-job-apply-workflow"><div class="a-attachment-select__item is-active"><p class="attachment-name">在线简历</p></div>
                  <a class="a-attachment-select__action-btn__delivery" onclick="document.body.dataset.sent='yes'">投递简历</a></div>
                """);
        var worker = new ZhiLian(mock(ZhilianService.class)); worker.setPage(page);
        worker.setPreferredResumeName("missing.pdf");
        assertFalse((boolean) ReflectionTestUtils.invokeMethod(worker, "submitSelectedResume", page.locator(".a-job-apply-workflow")));
        assertNull(page.locator("body").getAttribute("data-sent"));
    }

    @Test void zhilianRecognizesTheNewResumeAndGreetingSuccessMessage() {
        page.setContent("""
                <div class="job-list-panel"><div class="job-card job-card--active"><a class="job-card__name" href="/jobdetail/CC02J02.htm">AI产品经理</a>
                  <span class="job-card__company-name">公司二</span></div></div>
                <div class="job-detail-summary"><span class="job-detail-summary__title-text">AI产品经理</span><span class="job-detail-summary__company-name">公司二</span>
                  <button onclick="document.querySelector('#sent').hidden=false;this.textContent='继续沟通'">立即投递</button></div>
                <div id="sent" hidden><p>已向对方发送简历和打招呼语</p>
                  <button class="deliver-greeting-modal__btn--secondary" onclick="document.querySelector('#sent').hidden=true">留在此页</button></div>
                """);
        var service = mock(ZhilianService.class); var worker = new ZhiLian(service); worker.setPage(page);
        var config = new ZhilianConfig(); config.setKeywords(List.of("ai产品经理")); worker.setConfig(config); worker.prepare();
        ReflectionTestUtils.invokeMethod(worker, "deliverSplitSearch");
        verify(service).markDeliveredByJobId("CC02J02");
        assertEquals(1, ((List<?>) ReflectionTestUtils.getField(worker, "resultList")).size());
        assertTrue(page.locator("#sent").isHidden());
    }

    @Test void zhilianDoesNotCountExistingConversationsAsNewSubmissions() {
        page.setContent("""
                <div class="job-list-panel"><div class="job-card job-card--active"><a class="job-card__name" href="/jobdetail/CC03J03.htm">AI产品经理</a>
                  <span class="job-card__company-name">公司三</span></div></div>
                <div class="job-detail-summary"><span class="job-detail-summary__title-text">AI产品经理</span><span class="job-detail-summary__company-name">公司三</span>
                  <button onclick="document.body.dataset.clicked='yes'">继续沟通</button></div>
                """);
        var service = mock(ZhilianService.class); var worker = new ZhiLian(service); worker.setPage(page);
        var config = new ZhilianConfig(); config.setKeywords(List.of("ai产品经理")); worker.setConfig(config); worker.prepare();
        ReflectionTestUtils.invokeMethod(worker, "deliverSplitSearch");
        assertEquals(0, ((List<?>) ReflectionTestUtils.getField(worker, "resultList")).size());
        assertNull(page.locator("body").getAttribute("data-clicked"));
        verify(service, never()).markDeliveredByJobId(anyString());
    }
}
