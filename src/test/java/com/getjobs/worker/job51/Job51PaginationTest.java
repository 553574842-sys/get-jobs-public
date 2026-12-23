package com.getjobs.worker.job51;

import com.microsoft.playwright.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class Job51PaginationTest {
    @Test void matchesOnlyTheListedJob(){
        assertTrue(Job51.detailMatches("https://jobs.51job.com/beijing/123.html?s=sou",123));
        assertTrue(Job51.detailMatches("https://we.51job.com/pc/jobdetail?jobId=123",123));
        assertFalse(Job51.detailMatches("https://we.51job.com/pc/jobdetail?jobId=1234",123));
        assertFalse(Job51.detailMatches("https://jobs.51job.com.example.com/beijing/123.html",123));
    }
    @Test void missingReceiptSkipsOnlyWhenPageIsSafe() throws Exception {
        var worker=new Job51(null);
        Page page=mock(Page.class);
        worker.setPage(page);
        Locator empty=mock(Locator.class);
        when(page.locator(anyString())).thenReturn(empty);
        when(page.getByText(any(java.util.regex.Pattern.class))).thenReturn(empty);
        when(empty.first()).thenReturn(empty);
        var store=mock(com.getjobs.worker.service.DeliveryAttemptStore.class);
        var field=Job51.class.getDeclaredField("attempts");
        field.setAccessible(true);
        field.set(worker,store);
        var skip=Job51.class.getDeclaredMethod("skipUnconfirmed",String.class,String.class);
        skip.setAccessible(true);
        when(store.consecutiveUnconfirmed51()).thenReturn(1,2,3);
        assertEquals(true,skip.invoke(worker,"1","no receipt"));
        verify(store).uncertain("51job","1","no receipt");
        assertEquals(true,skip.invoke(worker,"2","no receipt"));
        assertEquals(false,skip.invoke(worker,"3","no receipt"));
        assertTrue(worker.getStopReason().contains("连续三次"));
        worker.prepare();
        when(page.evaluate(anyString())).thenReturn(true);
        assertEquals(false,skip.invoke(worker,"4","no receipt"));
        assertTrue(worker.getStopReason().contains("上限"));
    }

    @Test void doNotAdvanceTwiceAfterSlowNavigation() throws Exception {
        var worker=new Job51(null);
        Page page=mock(Page.class);
        worker.setPage(page);
        Locator absent=mock(Locator.class), current=mock(Locator.class), next=mock(Locator.class);
        when(page.locator(anyString())).thenReturn(absent);
        when(page.locator(startsWith(".el-pager"))).thenReturn(current);
        when(current.count()).thenReturn(1);
        when(current.innerText()).thenReturn("11");
        when(page.locator("button.btn-next:visible")).thenReturn(next);
        when(next.first()).thenReturn(next);
        var jump=Job51.class.getDeclaredMethod("jumpToPage",int.class);
        jump.setAccessible(true);
        assertEquals(true,jump.invoke(worker,11));
        verify(next,never()).click(any(Locator.ClickOptions.class));
    }
}
