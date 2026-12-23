package com.getjobs.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.application.service.OnlineExperienceService.*;
import com.getjobs.worker.manager.PlaywrightManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OnlineExperienceBatchServiceTest {
    @TempDir Path directory;
    SingleConnectionDataSource database;
    OnlineExperienceTaskStore store;
    OnlineExperienceBatchService batches;
    OnlineExperienceService online;
    PlaywrightManager browser;
    FakeSite site;
    BatchSelection selection;

    @BeforeEach void setup() {
        site = new FakeSite(); online = mock(OnlineExperienceService.class); browser = mock(PlaywrightManager.class);
        when(browser.callOnPlaywright(any())).thenAnswer(invocation -> ((Callable<?>) invocation.getArgument(0)).call());
        when(online.openBatchSite("boss")).thenAnswer(invocation -> site);
        when(online.claimBatch(anyString(), any())).thenAnswer(invocation -> {
            Consumer<BatchSelection> persist = invocation.getArgument(1); persist.accept(selection); return site;
        });
        connect();
    }
    void connect() {
        database = new SingleConnectionDataSource("jdbc:sqlite:" + directory.resolve("resume.db"), true);
        store = new OnlineExperienceTaskStore(database, new ObjectMapper()); store.initialize();
        batches = new OnlineExperienceBatchService(store, online, browser, false);
    }
    void restart() { batches.shutdown(); database.destroy(); connect(); batches.recover(); }
    @AfterEach void close() { batches.shutdown(); database.destroy(); }
    static Entry project(String name, String body) { return new Entry(Kind.PROJECT, name, "项目负责人", "2025-01", "2025-03", body, "", "", false); }
    String start(int count) {
        var inputs = new ArrayList<Input>();
        for (int n=0;n<count;n++) inputs.add(new Input(project("个人项目" + n, "已确认的项目描述" + n), "", false));
        selection = new BatchSelection("boss", site.read(true), OnlineExperienceService.changes(inputs, site.rows));
        return batches.create(UUID.randomUUID().toString()).id();
    }
    void finish(String id) {
        for(int n=0;n<150 && !OnlineExperienceTaskStore.TERMINAL.contains(batches.get(id).status());n++) {
            assertTrue(Set.of("queued","running","checking_result").contains(batches.get(id).status()), batches.get(id).toString());
            batches.runStep(id);
        }
        assertTrue(OnlineExperienceTaskStore.TERMINAL.contains(batches.get(id).status()), batches.get(id).toString());
    }
    @Test void tenSelectedEntriesContinueWithoutStartingEachOneAgain() {
        String id=start(10); finish(id);
        assertEquals(10,batches.get(id).verified()); assertEquals(10,site.saves); assertEquals(10,site.rows.size());
        assertEquals(10,new HashSet<>(site.rows.stream().map(r->r.entry().name()).toList()).size());
        assertEquals(site.read(true),store.get(id).snapshot());
    }
    @Test void restartBeforeSaveRechecksTheFormAndCompletesTheRemainingBatch() {
        String id=start(3); batches.runStep(id); assertEquals("ready",store.items(id).getFirst().status());
        assertEquals(0,site.saves); restart(); finish(id);
        assertEquals(3,site.saves); assertEquals(3,batches.get(id).verified());
    }
    @Test void restartAfterSaveBeforeReadbackReconcilesInsteadOfSavingTwice() {
        String id=start(3); batches.runStep(id); batches.runStep(id);
        assertEquals("checking_result",store.items(id).getFirst().status()); assertEquals(1,site.saves);
        restart(); batches.runStep(id);
        assertEquals("verified",store.items(id).getFirst().status()); assertEquals(1,site.saves);
        finish(id); assertEquals(3,site.saves); assertEquals(3,batches.get(id).verified());
    }
    @Test void restartAfterVerifiedCheckpointNeverReplaysCompletedEntries() {
        String id=start(4); for(int n=0;n<3;n++)batches.runStep(id);
        assertEquals(1,batches.get(id).verified()); restart(); finish(id);
        assertEquals(4,site.saves); assertEquals(4,batches.get(id).verified());
    }
    @Test void applicationRecoveryAutomaticallySchedulesAnUnfinishedBatch() throws Exception {
        String id=start(3);batches.runStep(id);batches.runStep(id);assertEquals(1,site.saves);
        batches.shutdown();database.destroy();
        database=new SingleConnectionDataSource("jdbc:sqlite:"+directory.resolve("resume.db"),true);
        store=new OnlineExperienceTaskStore(database,new ObjectMapper());store.initialize();
        batches=new OnlineExperienceBatchService(store,online,browser,true);
        System.setProperty("getjobs.online-experience.step-delay-ms","0");
        try {
            batches.recover();long deadline=System.currentTimeMillis()+8000;
            while(!batches.get(id).status().equals("completed")&&System.currentTimeMillis()<deadline)Thread.sleep(25);
            assertEquals("completed",batches.get(id).status(),batches.get(id).toString());
            assertEquals(3,batches.get(id).verified());assertEquals(3,site.saves);
        } finally {System.clearProperty("getjobs.online-experience.step-delay-ms");}
    }
    @Test void aLostSaveResponseCanBeRecoveredFromTheWebsiteWithoutResubmission() {
        String id=start(2); site.loseResponse=true; finish(id);
        assertEquals(2,site.saves); assertEquals(2,batches.get(id).verified());
    }
    @Test void unknownWriteResultNeverAutomaticallyClicksSaveAgain() {
        String id=start(1); site.unknownSave=true;
        for(int n=0;n<8;n++)batches.runStep(id);
        assertEquals("needs_review",batches.get(id).status()); assertEquals(1,site.saves); assertEquals(0,batches.get(id).verified());
        batches.command(id,"resume");for(int n=0;n<5;n++)batches.runStep(id);
        assertEquals(1,site.saves);assertEquals("needs_review",batches.get(id).status());
    }
    @Test void transientReadFailureRetriesTheSameBatch() {
        String id=start(3);site.readFailures=1;finish(id);assertEquals(3,site.saves);
    }
    @Test void pauseSurvivesRestartAndExplicitResumeContinuesTheSameTask() {
        String id=start(3);batches.runStep(id);batches.command(id,"pause");batches.runStep(id);
        assertEquals("paused",batches.get(id).status());restart();batches.runStep(id);
        assertEquals(0,site.saves);assertEquals("paused",batches.get(id).status());
        batches.command(id,"resume");finish(id);assertEquals(3,site.saves);
    }
    @Test void requiredInputResumesTheExistingFormWithoutLosingTheQueue() {
        String id=start(3);site.needsInput=true;batches.runStep(id);
        assertEquals("needs_input",batches.get(id).status()); assertEquals(3,batches.get(id).total());
        site.needsInput=false;batches.command(id,"resume");finish(id);assertEquals(3,site.saves);
    }
    @Test void accountChangePausesWithoutWritingToAnotherProfile() {
        String id=start(2);site.account="other";batches.runStep(id);
        assertEquals("waiting_verification",batches.get(id).status());assertEquals(0,site.saves);
        site.account="account";batches.command(id,"resume");finish(id);assertEquals(2,site.saves);
    }
    @Test void duplicateStartAndResumeRequestsDoNotCreateAnotherBatch() {
        String id=start(2);String token=store.get(id).token();
        assertEquals(id,batches.create(token).id());batches.command(id,"resume");batches.command(id,"resume");
        finish(id);assertEquals(2,site.saves);assertEquals(1,batches.list().size());
    }
    @Test void blockedChangesDoNotDiscardSupportedEntries() {
        selection=new BatchSelection("boss",site.read(true),List.of(new Change(0,Action.BLOCKED,null,project("待补字段","原文"),"需要补充"),
                new Change(1,Action.ADD,null,project("可执行项目","确认内容"),null)));
        String id=batches.create("mixed").id();finish(id);
        assertEquals("completed_with_issues",batches.get(id).status());assertEquals(1,batches.get(id).verified());assertEquals(1,batches.get(id).blocked());
    }
    @Test void changingAnotherEntryDuringSaveIsReportedRatherThanOverwrittenOrResubmitted() {
        site.rows.add(new Existing("original",project("原有经历","保留这段内容")));
        String id=start(1);site.modifyUnrelated=true;for(int n=0;n<8;n++)batches.runStep(id);
        assertEquals("needs_review",batches.get(id).status());assertEquals(1,site.saves);assertEquals(0,batches.get(id).verified());
    }
    @Test void repeatedEditorOpenFailuresKeepTheirRetryCountAcrossFormRebuilds() {
        String id=start(2);site.rejectEditor=true;
        for(int n=0;n<12&&!batches.get(id).status().equals("needs_review");n++)batches.runStep(id);
        assertEquals("needs_review",batches.get(id).status(),batches.get(id).toString());
        assertEquals(3,site.openAttempts);assertEquals(0,site.saves);assertEquals(2,batches.get(id).total());
        site.rejectEditor=false;batches.command(id,"resume");finish(id);
        assertEquals(2,batches.get(id).verified());assertEquals(2,site.saves);
    }
    @Test void sourceChangesStopNewWritesButAnAlreadySubmittedSaveIsReconciled(){
        String id=start(2);batches.runStep(id);batches.runStep(id);assertEquals(1,site.saves);
        doThrow(new Pause("source_changed","资料版本已更新")).when(online).validateSourceRefs(anyList());
        batches.runStep(id);assertEquals(1,batches.get(id).verified());
        batches.runStep(id);assertEquals("needs_review",batches.get(id).status());assertEquals(1,site.saves);
        assertEquals(1,batches.get(id).verified());assertTrue(batches.get(id).message().contains("资料版本"));
    }
    static class FakeSite implements Site {
        final List<Existing> rows=new ArrayList<>();Change pending;int saves,readFailures;String account="account";
        boolean loseResponse,unknownSave,needsInput,modifyUnrelated,rejectEditor;int openAttempts;
        public Snapshot read(boolean refresh){if(readFailures-->0)throw new RuntimeException("Timeout");return new Snapshot(account,List.copyOf(rows),"resume-1");}
        public void edit(Change change){openAttempts++;if(rejectEditor)throw new Pause("unsupported_page","编辑入口暂不可用");pending=change;}
        public boolean hasOpenForm(){return pending!=null;}
        public List<String> missing(Entry expected){return needsInput?List.of("网站职位选项"):List.of();}
        public String formState(){return pending==null?"":pending.after().toString();}
        public void save(){saves++;if(unknownSave)throw new RuntimeException("Timeout before result");
            if(pending.before()!=null)rows.removeIf(row->row.id().equals(pending.before().id()));
            rows.add(new Existing(pending.before()==null?"row-"+saves:pending.before().id(),pending.after()));pending=null;
            if(modifyUnrelated)rows.set(0,new Existing("original",project("原有经历","外部改动")));
            if(loseResponse){loseResponse=false;throw new RuntimeException("Timeout after saving");}}
        public void show(){}public void close(){}
    }
}
