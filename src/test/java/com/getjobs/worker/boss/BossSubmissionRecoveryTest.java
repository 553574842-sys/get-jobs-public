package com.getjobs.worker.boss;

import com.getjobs.worker.utils.Job;
import com.getjobs.worker.utils.PlaywrightUtil;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.InvocationTargetException;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BossSubmissionRecoveryTest {
    @Test void onlyDismissUnambiguousRemainingQuota(){
        String hint="温馨提示\\n您今天已与120位BOSS沟通，还剩30次沟通机会哦\\n好".replace("\\n","\n");
        assertTrue(Boss.positiveQuotaNotice(hint));
        assertFalse(Boss.positiveQuotaNotice(hint.replace("30次","0次")));
        assertNotNull(Boss.chatBlock(hint.replace("30次","0次")));
        assertFalse(Boss.positiveQuotaNotice(hint+"购买"));
    }
    @Test void classifiesChatLimits(){
        assertNotNull(Boss.chatBlock("今日沟通人数已达上限"));
        assertNotNull(Boss.chatBlock("请完成安全验证"));
        assertNull(Boss.chatBlock("岗位要求良好的沟通能力"));
    }
    private final Page listing = mock(Page.class);
    private final BrowserContext context = mock(BrowserContext.class);
    private final Boss boss = new Boss(null, null, null);

    private void prepare(Page... details) {
        BossConfig config = new BossConfig();
        config.setSayHi("测试文案");
        config.setAllowRepeatChat(false);
        boss.setConfig(config);
        boss.setPage(listing);
        Locator more = mock(Locator.class);
        when(listing.locator("a.more-job-btn")).thenReturn(more);
        when(more.count()).thenReturn(1);
        when(more.first()).thenReturn(more);
        when(more.getAttribute("href")).thenReturn("/job_detail/test.html");
        when(listing.context()).thenReturn(context);
        when(context.newPage()).thenReturn(details[0], details.length > 1 ? details[1] : details[0]);
    }

    private Page detail() {
        Page page = mock(Page.class);
        for (String selector : new String[]{"a.btn-startchat, a.op-btn-chat", "div#chat-input.chat-input[contenteditable='true'], textarea.input-area", "div.send-message, button[type='send'].btn-send, button.btn-send"}) {
            Locator element = mock(Locator.class);
            when(page.locator(selector)).thenReturn(element);
            when(element.count()).thenReturn(1);
            when(element.first()).thenReturn(element);
            when(element.isVisible()).thenReturn(true);
            when(element.textContent()).thenReturn("立即沟通");
            when(element.evaluate(anyString())).thenReturn("textarea");
        }
        Frame frame = mock(Frame.class);
        JSHandle before = mock(JSHandle.class), after = mock(JSHandle.class);
        when(page.frames()).thenReturn(java.util.List.of(frame));
        when(frame.waitForFunction(anyString(), any(), any(Frame.WaitForFunctionOptions.class))).thenReturn(before, before, after); // 会话就绪、发送前基线、发送后回读
        when(before.jsonValue()).thenReturn(java.util.Map.of("rootFound", true, "count", 0));
        when(after.jsonValue()).thenReturn(java.util.Map.of("rootFound", true, "count", 1, "status", "送达"));
        return page;
    }

    private boolean submit() throws Exception {
        var method = Boss.class.getDeclaredMethod("resumeSubmission", String.class, Job.class);
        method.setAccessible(true);
        return (boolean) method.invoke(boss, "ai产品经理", new Job());
    }

    @ParameterizedTest
    @ValueSource(strings = {"navigate", "chat"})
    void timeoutClosesFailedPageAndAllowsNextJob(String failure) throws Exception {
        Page failed = detail();
        Page next = detail();
        prepare(failed, next);
        if (failure.equals("navigate")) {
            when(failed.navigate(anyString())).thenThrow(new TimeoutError("test timeout"));
        } else {
            Locator blockedChat = failed.locator("a.btn-startchat, a.op-btn-chat");
            doThrow(new TimeoutError("test overlay timeout")).when(blockedChat).click();
        }
        try (var ignored = mockStatic(PlaywrightUtil.class)) {
            assertFalse(submit());
            assertTrue(submit());
        }
        verify(failed).close();
        verify(next).close();
        verify(failed.locator("div.send-message, button[type='send'].btn-send, button.btn-send"), never()).click();
        verify(next.locator("div.send-message, button[type='send'].btn-send, button.btn-send")).click();
        assertEquals(1, boss.getResultList().size());
    }

    @Test
    void closedBrowserIsNotMistakenForOneFailedJob() {
        Page failed = detail();
        prepare(failed);
        when(listing.isClosed()).thenReturn(true);
        when(failed.navigate(anyString())).thenThrow(new PlaywrightException("browser closed"));
        assertInstanceOf(PlaywrightException.class, assertThrows(InvocationTargetException.class, this::submit).getCause());
        verify(failed).close();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "GETJOBS_BROWSER_TEST", matches = "1")
    void guideClosesWithoutAnsweringQualificationQuestion() {
        try (Playwright playwright = Playwright.create(new Playwright.CreateOptions().setEnv(java.util.Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
             Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true))) {
            Page page = browser.newPage();
            page.setDefaultTimeout(5000);
            page.setContent("""
                    <button id="chat" onclick="document.querySelector('#result').textContent='clicked'">立即沟通</button>
                    <div id="result"></div>
                    <div class="dialog-wrap popup-guide-dialog" style="position:fixed;inset:0;background:white;z-index:10">
                      <div class="dialog-title"><a class="close" href="javascript:;" onclick="this.closest('.popup-guide-dialog').remove()">关闭</a></div>
                      <div>资质提示</div>
                      <button onclick="document.querySelector('#result').textContent='qualification-answered'">有这个证书</button>
                      <button onclick="document.querySelector('#result').textContent='qualification-answered'">还没有</button>
                    </div>
                    """);
            Boss.registerJobGuideHandler(page);
            page.locator("#chat").click();
            assertThat(page.locator("#result")).hasText("clicked");
            assertThat(page.locator(".popup-guide-dialog")).hasCount(0);
            page.close();
        }
    }
}
