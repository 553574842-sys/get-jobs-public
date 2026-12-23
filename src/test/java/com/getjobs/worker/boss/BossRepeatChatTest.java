package com.getjobs.worker.boss;

import com.getjobs.application.service.BossService;
import com.getjobs.worker.utils.Job;
import com.getjobs.worker.utils.PlaywrightUtil;
import com.microsoft.playwright.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BossRepeatChatTest {
    @ParameterizedTest
    @CsvSource(value = {"10-14K,false", "26-40K,false", "15-25K,true", "12-18K,true", "20-30K,true", "15-15K,true", "25-25K,true", "15-25K·13薪,true", "面议,false", "NULL,false"}, nullValues = "NULL")
    void checksExpectedSalaryBeforeOpeningChat(String salary, boolean matches) throws Exception {
        Boss boss = new Boss(null, null, null);
        BossConfig config = new BossConfig();
        config.setExpectedSalary(java.util.List.of(15, 25));
        boss.setConfig(config);
        Page page = mock(Page.class);
        when(page.locator("a.more-job-btn")).thenReturn(mock(Locator.class));
        boss.setPage(page);
        Job job = new Job();
        job.setSalary(salary);
        var submission = Boss.class.getDeclaredMethod("resumeSubmission", String.class, Job.class);
        submission.setAccessible(true);
        assertEquals(false, submission.invoke(boss, "ai产品经理", job));
        if (matches) verify(page).locator("a.more-job-btn");
        else verifyNoInteractions(page);
    }

    @ParameterizedTest
    @CsvSource({"立即沟通,false,true,false", "立即沟通,true,true,false", "继续沟通,false,false,false", "继续沟通,true,true,false", "立即沟通,,true,false", "继续沟通,,false,false", "已关闭,true,false,false", "继续沟通,true,false,true"})
    void sendsOnlyWhenButtonAndSwitchAllow(String text, Boolean enabled, boolean expected, boolean emptyMessages) throws Exception {
        BossService service = mock(BossService.class);
        Boss boss = new Boss(service, null, null);
        Runnable successfulContact = mock(Runnable.class);
        boss.setSuccessfulContactCallback(successfulContact);
        BossConfig config = new BossConfig();
        config.setAllowRepeatChat(enabled);
        config.setSayHi("您好，希望进一步沟通。");
        config.setRepeatChatMessages(emptyMessages ? " \n\t" : "\n  自定义跟进消息  \n\n");
        config.setEnableAI(true);
        boss.setConfig(config);
        Page listing = mock(Page.class);
        Page detail = mock(Page.class);
        BrowserContext context = mock(BrowserContext.class);
        Locator more = mock(Locator.class);
        Locator button = mock(Locator.class);
        Locator input = mock(Locator.class);
        Locator send = mock(Locator.class);
        when(listing.locator(anyString())).thenReturn(more);
        when(more.count()).thenReturn(1);
        when(more.first()).thenReturn(more);
        when(more.getAttribute("href")).thenReturn("/job_detail/test.html");
        when(listing.context()).thenReturn(context);
        when(context.newPage()).thenReturn(detail);
        when(detail.locator("a.btn-startchat, a.op-btn-chat")).thenReturn(button);
        when(button.count()).thenReturn(1);
        when(button.first()).thenReturn(button);
        when(button.textContent()).thenReturn(text);
        when(detail.locator("div#chat-input.chat-input[contenteditable='true'], textarea.input-area")).thenReturn(input);
        when(input.count()).thenReturn(1);
        when(input.first()).thenReturn(input);
        when(input.isVisible()).thenReturn(true);
        when(input.evaluate(anyString())).thenReturn("textarea");
        when(detail.locator("div.send-message, button[type='send'].btn-send, button.btn-send")).thenReturn(send);
        when(send.count()).thenReturn(1);
        when(send.first()).thenReturn(send);
        Frame frame = mock(Frame.class);
        JSHandle before = mock(JSHandle.class), after = mock(JSHandle.class);
        when(detail.frames()).thenReturn(java.util.List.of(frame));
        var sent=new java.util.concurrent.atomic.AtomicBoolean();
        doAnswer(call->{sent.set(true);return null;}).when(send).click();
        when(frame.waitForFunction(anyString(), any(), any(Frame.WaitForFunctionOptions.class)))
                .thenAnswer(call->sent.get()?after:before);
        when(before.jsonValue()).thenReturn(java.util.Map.of("rootFound", true, "count", 0));
        when(after.jsonValue()).thenReturn(java.util.Map.of("rootFound", true, "count", 1, "status", "送达"));
        boss.setPage(listing);
        var submission = Boss.class.getDeclaredMethod("resumeSubmission", String.class, Job.class);
        submission.setAccessible(true);
        Job job = new Job();
        if ("继续沟通".equals(text)) job.setJobInfo("已有会话不会调用AI重新分析此JD");
        try (var ignored = mockStatic(PlaywrightUtil.class)) {
            assertEquals(expected, submission.invoke(boss, "Java", job));
        }
        verify(button, times(expected ? 1 : 0)).click();
        verify(input, times(expected ? 1 : 0)).fill("继续沟通".equals(text) ? "自定义跟进消息" : config.getSayHi());
        verify(send, times(expected ? 1 : 0)).click();
        verify(successfulContact, times(expected ? 1 : 0)).run();
        verify(detail).close();
    }

    @Test
    void selectsOnlyNonBlankLinesAndKeepsUserText() {
        BossConfig config = new BossConfig();
        config.setRepeatChatMessages("\r\n 第一条 \r\n\t\r\n第二条？\r\n");
        for (int i = 0; i < 100; i++) {
            assertTrue(java.util.Set.of("第一条", "第二条？").contains(config.randomRepeatChatMessage()));
        }
        config.setRepeatChatMessages(" \n\t\r\n");
        assertNull(config.randomRepeatChatMessage());
        config.setRepeatChatMessages(null);
        assertNull(config.randomRepeatChatMessage());
    }

    @Test
    void includesSixDefaultFollowUpMessages() {
        BossConfig config = new BossConfig();
        assertEquals(6, config.getRepeatChatMessages().lines().count());
        assertTrue(config.getRepeatChatMessages().contains("请问贵公司还招人吗？"));
    }
}
