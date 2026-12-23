package com.getjobs.worker.boss;

import com.microsoft.playwright.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "GETJOBS_BROWSER_TEST", matches = "1")
class BossJobListTest {
    private Playwright playwright;
    private Browser browser;
    private Page page;
    private Boss boss;
    private final List<String> progress = new ArrayList<>();

    @BeforeEach
    void open() {
        System.setProperty("playwright.cli.dir", Path.of("build/patchright-driver").toAbsolutePath().toString());
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true));
        page = browser.newPage();
        boss = new Boss(null, null, null);
        boss.setPage(page);
        boss.setShouldStopCallback(() -> false);
        boss.setProgressCallback((message, current, total) -> progress.add(message));
    }

    @AfterEach
    void close() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    void readsFirstBatchWithoutPreloadingAndContinuesPastFirstScreen() {
        page.setContent("""
                <ul class="rec-job-list"><li class="job-card-box">first</li></ul>
                <script>
                  window.scrolls = 0;
                  window.scrollBy = () => {
                    window.scrolls++;
                    setTimeout(() => document.querySelector('ul').insertAdjacentHTML(
                      'beforeend', '<li class="job-card-box">next</li>'), 100);
                  };
                </script>
                """);
        int first = ReflectionTestUtils.invokeMethod(boss, "countJobCards");
        assertEquals(1, first);
        assertEquals(0, ((Number) page.evaluate("window.scrolls")).intValue());
        int next = ReflectionTestUtils.invokeMethod(boss, "loadNextJobBatch", "test", first);
        assertTrue(next > first);
        int later = ReflectionTestUtils.invokeMethod(boss, "loadNextJobBatch", "test", next);
        assertTrue(later > next);
        assertTrue(progress.stream().allMatch(message -> message.contains("加载更多")));
    }

    @Test
    void stopsWaitingWhenNoAdditionalCardsArriveAndReportsEachAttempt() {
        page.setContent("<ul class='rec-job-list'><li class='job-card-box'>only</li></ul>");
        long started = System.nanoTime();
        int count = ReflectionTestUtils.invokeMethod(boss, "loadNextJobBatch", "test", 1);
        assertEquals(1, count);
        assertEquals(3, progress.size());
        assertTrue((System.nanoTime() - started) / 1_000_000 < 20_000);
    }

    @Test
    void submitsTextThroughBubblingInputAndConfirmsDeliveryWithoutImage() {
        page.route("https://boss-fixture.invalid/**", route -> route.fulfill(new Route.FulfillOptions()
                .setContentType("text/html; charset=utf-8").setBody("""
                <a class="btn-startchat">立即沟通</a>
                <div id="editor"><div id="chat-input" class="chat-input" contenteditable="true"></div></div>
                <button class="btn-send" onclick="send()">发送</button>
                <div class="chat-record"><ul></ul></div>
                <script>
                  window.draft = '';
                  document.querySelector('#editor').addEventListener('input', event => window.draft = event.target.innerText);
                  function send() {
                    if (!window.draft) return;
                    const item = document.createElement('li'); item.className='message-item item-myself';
                    const content=document.createElement('div'); content.className='message-content';
                    const text=document.createElement('span'); text.className='text-content'; text.textContent=window.draft;
                    const status=document.createElement('span'); status.className='message-status'; status.textContent='送达';
                    content.append(status,text); item.append(content); document.querySelector('ul').append(item);
                  }
                </script>
                """)));
        BossConfig config = new BossConfig();
        config.setSayHi("test greeting");
        config.setSendImgResume(false);
        boss.setConfig(config);
        var receipts = new java.util.concurrent.atomic.AtomicInteger();
        boss.setSuccessfulContactCallback(receipts::incrementAndGet);
        assertTrue((boolean) ReflectionTestUtils.invokeMethod(boss, "submitInDetailPage", "test",
                new com.getjobs.worker.utils.Job(), "https://boss-fixture.invalid/job_detail/test.html", page));
        assertEquals("test greeting", page.evaluate("window.draft"));
        assertEquals(1, receipts.get());
        assertEquals(1, boss.getResultList().size());
    }

    @Test
    void receiptIgnoresIncomingAndOldMessagesAndRequiresDeliveredNewText() {
        page.setContent("""
                <div class="chat-record"><ul>
                  <li class="message-item item-myself"><div class="message-content"><span class="message-status">送达</span><span class="text-content">test greeting</span></div></li>
                  <li class="message-item item-friend"><div class="message-content">test greeting</div><span class="message-status">已读</span></li>
                </ul></div>
                """);
        org.json.JSONObject before = ReflectionTestUtils.invokeMethod(boss, "readOwnTextMessageState", page, "test greeting");
        assertEquals(1, before.getInt("count"));
        page.evaluate("""
                document.querySelector('ul').insertAdjacentHTML('beforeend',
                  '<li class="message-item item-myself"><div class="message-content"><span class="message-status">送达</span><span class="text-content">test greeting</span></div></li>')
                """);
        assertTrue((boolean) ReflectionTestUtils.invokeMethod(boss, "waitForTextMessageSent", page, "test greeting", 1));
        page.evaluate("document.querySelector('li:last-child .message-status').textContent='发送失败'");
        assertFalse((boolean) ReflectionTestUtils.invokeMethod(boss, "waitForTextMessageSent", page, "test greeting", 1));
    }

    @Test
    void loginDialogOverridesStaleAccount(){
        page.route("https://www.zhipin.com/**",r->r.fulfill(new Route.FulfillOptions()
            .setContentType("text/html").setBody("<li class='nav-figure'>account</li><div class='boss-login-dialog'>登录</div>")));
        page.navigate("https://www.zhipin.com/job_detail/test.html");
        assertTrue(Boss.loginPrompt(page));
        assertFalse(com.getjobs.worker.manager.PlaywrightManager.bossAccountVisible(page));
        page.evaluate("document.querySelector('.boss-login-dialog').remove()");
        assertFalse(Boss.loginPrompt(page));
        assertTrue(com.getjobs.worker.manager.PlaywrightManager.bossAccountVisible(page));
        page.setContent("<div>loading</div>");
        assertFalse(com.getjobs.worker.manager.PlaywrightManager.bossAccountVisible(page));
    }

    @Test
    void payRequiresSameIdentity(){
        page.setContent("<li><a class='job-name' href='https://www.zhipin.com/job_detail/abc.html'>AI产品经理</a><span class='salary'>18-25K</span></li>");
        Locator card=page.locator("li");
        assertEquals("18-25K",boss.listedPay(card,"abc","AI产品经理"));
        assertEquals("",boss.listedPay(card,"other","AI产品经理"));
        assertEquals("",boss.listedPay(card,"abc","项目经理"));
    }

    @Test
    void alternateSearchCardsAreReadable() {
        page.setContent("<ul class='job-list-box'><li class='job-card-wrapper'>AI产品经理</li></ul>");
        ReflectionTestUtils.invokeMethod(boss,"waitForJobList");
        assertEquals(1,(int)ReflectionTestUtils.invokeMethod(boss,"countJobCards"));
    }

    @Test
    void cancellationDoesNotScrollAndEmptyListReturnsZero() {
        page.setContent("<ul class='rec-job-list'></ul><script>window.scrolls=0;window.scrollBy=()=>window.scrolls++;</script>");
        assertEquals(0, (int) ReflectionTestUtils.invokeMethod(boss, "countJobCards"));
        boss.setShouldStopCallback(() -> true);
        assertEquals(0, (int) ReflectionTestUtils.invokeMethod(boss, "loadNextJobBatch", "test", 0));
        assertEquals(0, ((Number) page.evaluate("window.scrolls")).intValue());
        assertTrue(progress.isEmpty());
    }
}
