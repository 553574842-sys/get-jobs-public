package com.getjobs.worker.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryTaskPersistenceTest {
    @TempDir Path directory;SQLiteDataSource source;DeliveryTaskStore store;
    @BeforeEach void setup(){source=new SQLiteDataSource();source.setUrl("jdbc:sqlite:"+directory.resolve("tasks.db"));store=new DeliveryTaskStore(source,new ObjectMapper());store.initialize();}
    DeliveryTaskState load(){var task=new DeliveryTaskState("51job",60000);task.attach(new DeliveryTaskStore(source,new ObjectMapper()));return task;}
    @Test void aSafeWaitingCheckpointRestoresTheSameTaskCountsAndScopeAfterShutdown()throws Exception{
        var task=load();var waiting=new CountDownLatch(1);
        var thread=Thread.ofVirtual().start(()->task.execute(m->{if(task.snapshot().get("phase").equals("waiting"))waiting.countDown();},()->{task.running();task.checkScope(Map.of("city","北京"));task.recordConfirmed();return DeliveryTaskState.Round.done(1);}));
        assertTrue(waiting.await(3,TimeUnit.SECONDS));String id=(String)task.snapshot().get("taskId");task.shutdown();thread.join(2000);assertFalse(thread.isAlive());
        var resumed=load();assertEquals(id,resumed.snapshot().get("taskId"));assertEquals(1,resumed.snapshot().get("confirmedThisRun"));assertTrue((boolean)resumed.snapshot().get("resumeAvailable"));
        // Use an expired deadline to exercise the next round without a real wait.
        var saved=store.latest("51job");store.save(new DeliveryTaskStore.Saved(saved.id(),saved.platform(),saved.phase(),saved.message(),saved.startedAt(),saved.updatedAt(),0,saved.confirmed(),saved.rounds(),saved.intent(),saved.scope()));resumed=load();var same=resumed;
        same.execute(m->{},()->{same.checkScope(Map.of("city","北京"));same.recordConfirmed();return DeliveryTaskState.Round.review(1,"需要核对下一条");},true);
        assertEquals(id,same.snapshot().get("taskId"));assertEquals(2,same.snapshot().get("confirmedThisRun"));assertEquals(2,store.latest("51job").confirmed());assertEquals(1,store.history().size());
    }
    @Test void anInterruptedBrowserOperationKeepsCountsAndRequiresReviewRatherThanReplaying(){
        store.save(new DeliveryTaskStore.Saved("task","51job","running","已点击申请",1,2,0,4,1,true,"scope"));var task=load();var calls=new AtomicInteger();
        assertEquals("blocked",task.snapshot().get("phase"));assertEquals(4,task.snapshot().get("confirmedThisRun"));assertFalse((boolean)task.snapshot().get("resumeAvailable"));
        task.execute(m->{},()->{calls.incrementAndGet();return DeliveryTaskState.Round.done(0);});assertEquals(0,calls.get());
        task.stop();task.execute(m->{},()->{calls.incrementAndGet();return DeliveryTaskState.Round.review(0,"新任务检查");});assertEquals(1,calls.get());assertNotEquals("task",task.snapshot().get("taskId"));assertEquals(2,store.history().size());
    }
    @Test void aManualStopWinsEvenIfRecoveryWasAlreadyScheduled(){
        store.save(new DeliveryTaskStore.Saved("task","51job","waiting","等待下一轮",1,2,0,3,1,true,null));var task=load();assertTrue((boolean)task.snapshot().get("resumeAvailable"));
        task.stop();var calls=new AtomicInteger();task.execute(m->{},()->{calls.incrementAndGet();return DeliveryTaskState.Round.done(0);},true);
        assertEquals(0,calls.get());assertEquals("stopped",store.latest("51job").phase());assertFalse((boolean)load().snapshot().get("resumeAvailable"));
    }
    @Test void changedConditionsCannotReuseAnOlderTaskAuthorization(){
        store.save(new DeliveryTaskStore.Saved("task","51job","waiting","等待下一轮",1,2,0,3,1,true,store.scope(Map.of("city","北京"))));var task=load();var sends=new AtomicInteger();
        task.execute(m->{},()->{task.checkScope(Map.of("city","上海"));sends.incrementAndGet();return DeliveryTaskState.Round.done(0);},true);
        assertEquals(0,sends.get());assertEquals("blocked",task.snapshot().get("phase"));assertTrue(task.message().contains("已变化"));assertEquals(3,task.snapshot().get("confirmedThisRun"));
    }
    @Test void aPreSearchLoginPauseCanContinueTheSameTaskWhenAuthenticationReturns(){
        var task=load();task.execute(m->{},DeliveryTaskState.Round::login);String id=(String)task.snapshot().get("taskId");
        assertEquals("waiting_login",task.snapshot().get("phase"));assertTrue((boolean)task.snapshot().get("resumeAvailable"));
        var recovered=load();recovered.execute(m->{},()->DeliveryTaskState.Round.review(2,"下一条需要处理"),true);
        assertEquals(id,recovered.snapshot().get("taskId"));assertEquals(2,recovered.snapshot().get("confirmedThisRun"));
    }
    @Test void anUnavailableCheckpointStorePreventsTheFirstBrowserRound(){
        var broken=mock(DeliveryTaskStore.class);doThrow(new IllegalStateException("disk full")).when(broken).save(any());
        var task=new DeliveryTaskState("51job",1);task.attach(broken);var calls=new AtomicInteger();task.execute(m->{},()->{calls.incrementAndGet();return DeliveryTaskState.Round.done(1);});
        assertEquals(0,calls.get());assertFalse(task.isActive());assertEquals("blocked",task.snapshot().get("phase"));
    }
}
