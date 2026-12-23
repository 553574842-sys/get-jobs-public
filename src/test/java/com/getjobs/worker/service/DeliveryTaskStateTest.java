package com.getjobs.worker.service;

import com.getjobs.worker.dto.JobProgressMessage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DeliveryTaskStateTest {
    @Test void aYieldedSliceReleasesTheBrowserAndContinuesWithoutWaitingForTheFullRefresh()throws Exception{
        var task=new DeliveryTaskState("boss",300_000);var calls=new AtomicInteger();var firstSlice=new CountDownLatch(1);
        var browser=java.util.concurrent.Executors.newSingleThreadExecutor();
        Thread runner=Thread.ofVirtual().start(()->task.execute(event->{},()->{
            try{return browser.submit(()->{
                task.running();com.getjobs.worker.utils.DeliveryRoundBudget.beginMillis(0);
                try{if(calls.incrementAndGet()==1){assertTrue(com.getjobs.worker.utils.DeliveryRoundBudget.reached());firstSlice.countDown();return DeliveryTaskState.Round.done(1);}
                    task.stop();return DeliveryTaskState.Round.done(0);
                }finally{com.getjobs.worker.utils.DeliveryRoundBudget.clear();}
            }).get();}catch(Exception e){throw new RuntimeException(e);}
        }));
        try{assertTrue(firstSlice.await(2,TimeUnit.SECONDS));assertEquals("other-platform",browser.submit(()->"other-platform").get(2,TimeUnit.SECONDS));
            runner.join(2000);assertFalse(runner.isAlive());assertEquals(2,calls.get());assertEquals(1,task.snapshot().get("confirmedThisRun"));assertEquals(1,task.snapshot().get("roundsCompleted"));
        }finally{task.stop();runner.join(2000);browser.shutdownNow();}
    }
    @Test void normalEndRefreshesButAnUncertainReceiptBlocksAutomaticRetry() {
        var task = new DeliveryTaskState("boss", 5);
        var calls = new AtomicInteger();
        List<JobProgressMessage> events = new CopyOnWriteArrayList<>();
        task.execute(events::add, () -> {
            task.running();
            return calls.incrementAndGet() == 1 ? DeliveryTaskState.Round.done(2)
                    : DeliveryTaskState.Round.review(1, "发送结果待核对");
        });
        assertEquals(2, calls.get());
        assertEquals(3, task.snapshot().get("confirmedThisRun"));
        assertEquals("blocked", task.snapshot().get("phase"));
        assertFalse(task.isActive());
        assertEquals("warning", events.getLast().getType());
        assertTrue(events.stream().noneMatch(event -> "success".equals(event.getType())));
    }

    @Test void stopWakesTheRefreshWaitImmediately() throws Exception {
        var task = new DeliveryTaskState("51job", 60_000);
        var waiting = new CountDownLatch(1);
        Thread thread = Thread.ofVirtual().start(() -> task.execute(event -> {
            if ("waiting".equals(task.snapshot().get("phase"))) waiting.countDown();
        }, () -> DeliveryTaskState.Round.done(0)));
        try {
            assertTrue(waiting.await(2, TimeUnit.SECONDS));
            assertTrue(task.isActive());
            task.stop();
            thread.join(2000);
            assertFalse(thread.isAlive());
            assertFalse(task.isActive());
            assertEquals("stopped", task.snapshot().get("phase"));
            assertEquals(0L, task.snapshot().get("nextRunAt"));
        } finally { task.stop(); thread.join(2000); }
    }

    @Test void aStoppingTaskRetainsOwnershipUntilTheBrowserCallActuallyExits() throws Exception {
        var task = new DeliveryTaskState("zhilian", 1);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var duplicateCalls = new AtomicInteger();
        Thread thread = Thread.ofVirtual().start(() -> task.execute(event -> {}, () -> {
            task.running(); entered.countDown();
            try { assertTrue(release.await(3, TimeUnit.SECONDS)); }
            catch (InterruptedException e) { throw new RuntimeException(e); }
            return DeliveryTaskState.Round.done(1);
        }));
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            task.stop();
            assertEquals("stopping", task.snapshot().get("phase"));
            assertTrue(task.isActive());
            task.execute(event -> {}, () -> { duplicateCalls.incrementAndGet(); return DeliveryTaskState.Round.done(0); });
            assertEquals(0, duplicateCalls.get());
            release.countDown(); thread.join(2000);
            assertFalse(task.isActive());
            assertEquals(1, task.snapshot().get("confirmedThisRun"));
        } finally { release.countDown(); task.stop(); thread.join(2000); }
    }

    @Test void exceptionsRemainVisibleAndDoNotReportSuccessfulCompletion() {
        var task = new DeliveryTaskState("liepin", 1);
        List<JobProgressMessage> events = new CopyOnWriteArrayList<>();
        task.execute(events::add, () -> { throw new IllegalStateException("网页结构变化"); });
        assertEquals("blocked", task.snapshot().get("phase"));
        assertTrue(task.message().contains("网页结构变化"));
        assertEquals("error", events.getLast().getType());
        assertEquals(0, task.snapshot().get("confirmedThisRun"));
    }

    @Test void perReceiptCountsAreLiveAndNotAddedAgainWhenTheRoundFinishes() {
        var task = new DeliveryTaskState("boss", 1);
        task.execute(event -> {}, () -> {
            task.running(); task.recordConfirmed();
            assertEquals(1, task.snapshot().get("confirmedThisRun"));
            task.recordConfirmed();
            return DeliveryTaskState.Round.review(2, "下一份申请待核对");
        });
        assertEquals(2, task.snapshot().get("confirmedThisRun"));
    }

    @Test void browserErrorsDoNotExposeRawStacksInTheTaskPage() {
        var task = new DeliveryTaskState("liepin", 1);
        task.execute(event -> {}, () -> { throw new IllegalStateException("Error {\nTimeout 30000ms exceeded\nstack=internal"); });
        assertTrue(task.message().contains("页面响应超时"));
        assertFalse(task.message().contains("stack="));
        assertFalse(task.message().contains("\n"));
    }
}
