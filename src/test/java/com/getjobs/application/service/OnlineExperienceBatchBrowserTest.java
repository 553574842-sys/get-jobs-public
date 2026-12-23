package com.getjobs.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.application.service.OnlineExperienceService.*;
import com.getjobs.worker.boss.BossOnlineExperience;
import com.getjobs.worker.manager.PlaywrightManager;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Callable;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="GETJOBS_BROWSER_TEST", matches="1")
class OnlineExperienceBatchBrowserTest {
    @TempDir Path directory;
    Playwright playwright; Browser chrome; Page page; PlaywrightManager manager;
    OnlineExperienceService online; OnlineExperienceBatchService batches; OnlineExperienceTaskStore store;
    SingleConnectionDataSource database;
    @BeforeEach void setup() throws Exception {
        System.setProperty("playwright.cli.dir",Path.of("build/patchright-driver").toAbsolutePath().toString());
        playwright=Playwright.create();chrome=playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true));
        page=chrome.newPage();page.setDefaultTimeout(3000);
        String fixture=Files.readString(Path.of("src/test/fixtures/boss-online-experience.html"));
        page.route("**/*",route->{if(route.request().url().equals(BossOnlineExperience.URL))route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody(fixture));else route.abort();});
        page.navigate(BossOnlineExperience.URL);
        manager=mock(PlaywrightManager.class);when(manager.newOnlineResumePage()).thenReturn(page);
        when(manager.callOnPlaywright(any())).thenAnswer(call->((Callable<?>)call.getArgument(0)).call());
        online=new OnlineExperienceService(manager);connect();
    }
    void connect(){
        database=new SingleConnectionDataSource("jdbc:sqlite:"+directory.resolve("tasks.db"),true);
        store=new OnlineExperienceTaskStore(database,new ObjectMapper());store.initialize();
        batches=new OnlineExperienceBatchService(store,online,manager,false);
    }
    void restart(){batches.shutdown();database.destroy();connect();batches.recover();}
    @AfterEach void close(){if(batches!=null)batches.shutdown();if(database!=null)database.destroy();if(chrome!=null)chrome.close();if(playwright!=null)playwright.close();}
    int saves(){return ((Number)page.evaluate("()=>Number(localStorage.saves||0)")).intValue();}
    void complete(String id){
        for(int n=0;n<150&&!OnlineExperienceTaskStore.TERMINAL.contains(batches.get(id).status());n++){
            assertTrue(Set.of("queued","running","checking_result").contains(batches.get(id).status()),batches.get(id).toString());batches.runStep(id);
        }
        assertEquals("completed",batches.get(id).status(),batches.get(id).toString());
    }
    @Test void tenBrowserFormsContinueAcrossApplicationRestartsAndPreserveUnselectedEntries() throws Exception {
        List<Map<String,Object>> seed=new ArrayList<>();
        seed.add(Map.of("id",1,"kind","PROJECT","name","原有保留项目","role","项目成员","start","2022-03","end","2022-05","description","保留这段原文","achievement","保留业绩"));
        for(int n=0;n<5;n++)seed.add(Map.of("id",10+n,"kind","PROJECT","name","连续填写项目"+n,"role","项目成员","start","2022-03","end","2022-05","description","原描述"+n,"achievement",""));
        page.evaluate("rows=>window.seed(rows)",seed);
        List<Input> inputs=new ArrayList<>();
        for(int n=0;n<10;n++)inputs.add(new Input(new Entry(Kind.PROJECT,"连续填写项目"+n,"项目成员","2022-03","2022-05","核对后的项目描述"+n,"","",false),"",false));
        Preview preview=online.preview("boss",inputs);assertEquals("ready",preview.status());
        String id=batches.create(preview.token()).id();
        batches.runStep(id);assertEquals("ready",store.items(id).getFirst().status());
        restart(); // process state is gone before the first Save click
        for(int n=0;n<30&&!store.items(id).getFirst().status().equals("checking_result");n++)batches.runStep(id);
        assertEquals("checking_result",store.items(id).getFirst().status(),batches.get(id).toString());
        assertEquals(1,saves());restart(); // website saved; no readback checkpoint yet
        batches.runStep(id);assertEquals(1,batches.get(id).verified());assertEquals(1,saves());
        for(int n=0;n<90&&batches.get(id).verified()<5;n++)batches.runStep(id);
        assertEquals(5,batches.get(id).verified(),batches.get(id).toString());
        restart(); // completed rows must not be replayed
        complete(id);
        assertEquals(10,batches.get(id).verified());assertEquals(10,saves());
        Snapshot after=new BossOnlineExperience(page).read(true);assertEquals(11,after.entries().size());
        assertEquals("保留这段原文",after.entries().stream().filter(r->r.entry().name().equals("原有保留项目")).findFirst().orElseThrow().entry().description());
        assertEquals(10,after.entries().stream().filter(r->r.entry().description().startsWith("核对后的项目描述")).count());
        Path out=Path.of("outputs/online-experience-continuous-20261210");Files.createDirectories(out);
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(out.resolve("browser-ten-entry-verification.json").toFile(),Map.of(
                "test","isolated browser fixture; real recruitment writes are verified separately","verified",10,"saveClicks",saves(),
                "restartCheckpoints",List.of("before-save","after-save-before-readback","after-verified"),"unselectedEntryPreserved",true));
        page.screenshot(new Page.ScreenshotOptions().setPath(out.resolve("browser-ten-entries.png")).setFullPage(true));
    }
}
