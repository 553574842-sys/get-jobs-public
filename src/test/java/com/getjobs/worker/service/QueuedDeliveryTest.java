package com.getjobs.worker.service;

import com.getjobs.application.service.ConfigService;
import com.getjobs.worker.boss.Boss;
import com.getjobs.worker.job51.Job51;
import com.getjobs.worker.manager.PlaywrightManager;
import com.microsoft.playwright.Page;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class QueuedDeliveryTest {
    @Test void cancellingAQueuedPlatformDoesNotApplyOrReleaseARunningPlatformsOwnership() throws Exception {
        var manager = mock(PlaywrightManager.class);
        var config = mock(ConfigService.class);
        when(config.getBossConfig()).thenReturn(new com.getjobs.worker.boss.BossConfig());
        var quota = mock(BossDailyQuota.class);
        @SuppressWarnings("unchecked") var bossProvider = (ObjectProvider<Boss>) mock(ObjectProvider.class);
        @SuppressWarnings("unchecked") var job51Provider = (ObjectProvider<Job51>) mock(ObjectProvider.class);
        var boss = mock(Boss.class);
        when(bossProvider.getObject()).thenReturn(boss);
        when(manager.getBossPage()).thenReturn(mock(Page.class));
        when(manager.isLoggedIn("boss")).thenReturn(true);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var queued = new CountDownLatch(1);
        var submissions = new AtomicInteger();
        ExecutorService browser = Executors.newSingleThreadExecutor();
        when(manager.callOnPlaywright(any())).thenAnswer(invocation -> {
            Callable<?> action = invocation.getArgument(0);
            Future<?> future = browser.submit(action);
            if (submissions.incrementAndGet() == 2) queued.countDown();
            return future.get(5, TimeUnit.SECONDS);
        });
        when(boss.execute()).thenAnswer(invocation -> { entered.countDown(); assertTrue(release.await(4, TimeUnit.SECONDS)); return 0; });
        var bossTask = new BossJobService(manager, config, bossProvider, quota);
        var queuedTask = new Job51JobService(manager, job51Provider, config);
        Thread first = Thread.ofVirtual().start(() -> bossTask.executeDelivery(event -> {}));
        Thread second = null;
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            second = Thread.ofVirtual().start(() -> queuedTask.executeDelivery(event -> {}));
            assertTrue(queued.await(2, TimeUnit.SECONDS));
            assertEquals("running", bossTask.getStatus().get("phase"));
            assertEquals("queued", queuedTask.getStatus().get("phase"));
            queuedTask.stopDelivery();
            assertTrue(queuedTask.isRunning());
            assertEquals("stopping", queuedTask.getStatus().get("phase"));
            assertEquals("running", bossTask.getStatus().get("phase"));
            bossTask.stopDelivery(); release.countDown();
            first.join(2000); second.join(2000);
            assertFalse(first.isAlive()); assertFalse(second.isAlive());
            verify(job51Provider, never()).getObject();
            assertEquals("stopped", queuedTask.getStatus().get("phase"));
        } finally {
            bossTask.stopDelivery(); queuedTask.stopDelivery(); release.countDown();
            first.join(2000); if (second != null) second.join(2000); browser.shutdownNow();
        }
    }
}
