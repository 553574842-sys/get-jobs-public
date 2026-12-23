package com.getjobs.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.application.service.OnlineExperienceService.*;
import com.getjobs.worker.boss.BossOnlineExperience;
import com.getjobs.worker.manager.PlaywrightManager;
import com.getjobs.worker.online.OnlineResumePortal;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Callable;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="GETJOBS_BROWSER_TEST",matches="1")
class OnlineExperiencePlatformBatchTest {
    @TempDir Path directory;
    Playwright playwright;Browser chrome;Page page;PlaywrightManager manager;
    SingleConnectionDataSource database;OnlineExperienceTaskStore store;OnlineExperienceService online;OnlineExperienceBatchService batches;
    String resumeUrl;
    @BeforeEach void setup(){
        System.setProperty("playwright.cli.dir",Path.of("build/patchright-driver").toAbsolutePath().toString());
        playwright=Playwright.create();chrome=playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true));
        page=chrome.newPage();page.setDefaultTimeout(3000);manager=mock(PlaywrightManager.class);
        when(manager.newOnlineResumePage()).thenReturn(page);when(manager.callOnPlaywright(any())).thenAnswer(call->((Callable<?>)call.getArgument(0)).call());connect();
    }
    void connect(){
        database=new SingleConnectionDataSource("jdbc:sqlite:"+directory.resolve("platform.db"),true);
        store=new OnlineExperienceTaskStore(database,new ObjectMapper());store.initialize();online=new OnlineExperienceService(manager);
        batches=new OnlineExperienceBatchService(store,online,manager,false);
    }
    void restart(){batches.shutdown();database.destroy();connect();batches.recover();}
    @AfterEach void close(){batches.shutdown();database.destroy();chrome.close();playwright.close();}
    void fixture(String name,String url)throws Exception{
        String html=Files.readString(Path.of("src/test/fixtures/"+name));
        page.route("**/*",route->{if(route.request().url().equals(url))route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody(html));
            else if(route.request().url().endsWith("/login"))route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<p>扫码登录</p>"));else route.abort();});
        page.navigate(url);
    }
    int saves(){return((Number)page.evaluate("()=>Number(localStorage.saves||0)")).intValue();}
    void finish(String id){
        for(int n=0;n<100&&!OnlineExperienceTaskStore.TERMINAL.contains(batches.get(id).status());n++){
            assertTrue(Set.of("queued","running","checking_result").contains(batches.get(id).status()),batches.get(id).toString());batches.runStep(id);
        }
        assertEquals("completed",batches.get(id).status(),batches.get(id).toString());
    }
    @ParameterizedTest @ValueSource(strings={"liepin","zhilian","51job"})
    void restartAfterSavingContinuesForEveryAdapter(String platform)throws Exception{
        String id=startPlatform(platform);int count=batches.get(id).total();batches.runStep(id);batches.runStep(id);
        assertEquals("checking_result",store.items(id).getFirst().status(),batches.get(id).toString());assertEquals(1,saves());
        restart();batches.runStep(id);
        assertEquals("verified",store.items(id).getFirst().status(),batches.get(id).toString());
        finish(id);assertEquals(count,batches.get(id).verified());assertEquals(count,saves());
    }
    @ParameterizedTest @ValueSource(strings={"liepin","zhilian","51job"})
    void returningFromLoginRebuildsALostFormAndContinuesTheBatch(String platform)throws Exception{
        String id=startPlatform(platform);batches.runStep(id);assertEquals("ready",store.items(id).getFirst().status());
        var address=java.net.URI.create(resumeUrl);page.navigate(address.getScheme()+"://"+address.getHost()+"/login");
        for(int n=0;n<4&&!batches.get(id).status().equals("waiting_verification");n++)batches.runStep(id);
        assertEquals("waiting_verification",batches.get(id).status());assertEquals(0,saves());
        page.navigate(resumeUrl);batches.command(id,"resume");finish(id);
        assertEquals(batches.get(id).total(),batches.get(id).verified());assertEquals(batches.get(id).total(),saves());
    }
    private String startPlatform(String platform)throws Exception{
        String url=platform.equals("51job")?OnlineResumePortal.JOB51_URL:platform.equals("liepin")?"https://c.liepin.com/resume/edit":OnlineResumePortal.ZHILIAN_URL;
        resumeUrl=url;
        fixture(platform.equals("51job")?"job51-online-experience.html":"recruiting-online-experience.html",url);
        var probe=new Entry(Kind.PROJECT,"读取已有项目","","2025-01","2025-03","预览", "","",false);
        var listing=online.preview(platform,List.of(new Input(probe,"",false)));assertEquals("ready",listing.status(),listing.message());
        List<Existing> selected=platform.equals("51job")?listing.existing():List.of(listing.existing().get(0),listing.existing().get(1),listing.existing().getLast());
        var inputs=selected.stream().map(row->{var e=row.entry();return new Input(new Entry(e.kind(),e.name(),e.role(),e.start(),e.end(),
                "已核对的连续更新："+e.name(),"","",false),row.id(),false);}).toList();
        var preview=online.preview(platform,inputs);assertTrue(preview.changes().stream().allMatch(c->c.action()==Action.UPDATE),preview.changes().toString());
        return batches.create(preview.token()).id();
    }
    @Test void bossWorkIndustryVerificationSurvivesANewAdapter()throws Exception{
        fixture("boss-online-experience.html",BossOnlineExperience.URL);
        page.evaluate("rows=>window.seed(rows)",List.of(Map.of("id",1,"kind","WORK","name","连续验收公司","role","软件工程师",
                "industry","软件服务","start","2020-01","end","2022-05","description","原工作描述","privacy",true)));
        var e=new Entry(Kind.WORK,"连续验收公司","软件工程师","2020-01","2022-05","已核对的新职责","","",false);
        var preview=online.preview("boss",List.of(new Input(e,"",false)));assertEquals(Action.UPDATE,preview.changes().getFirst().action());
        String id=batches.create(preview.token()).id();batches.runStep(id);batches.runStep(id);assertEquals(1,saves());
        restart();batches.runStep(id);assertEquals("verified",store.items(id).getFirst().status(),batches.get(id).toString());finish(id);assertEquals(1,saves());
    }
    @Test void fourKindsContinueAfterEducationSaveAndNewAdapter()throws Exception{
        fixture("boss-online-experience.html",BossOnlineExperience.URL);
        page.evaluate("rows=>window.seed(rows)",List.of(
                Map.of("id",1,"kind","EDUCATION","name","示例大学","major","建筑设计","degree","硕士","educationType","全日制","start","2024","end","2025","description","原在校经历","thesisTitle","保持论文原值"),
                Map.of("id",2,"kind","WORK","name","示例公司","role","产品经理","industry","软件服务","start","2025-01","end","2025-03","description","原职责"),
                Map.of("id",3,"kind","INTERNSHIP","name","示例实习公司","role","产品实习生","industry","软件服务","start","2024-01","end","2024-03","description","原职责"),
                Map.of("id",4,"kind","PROJECT","name","示例项目","role","项目负责人","start","2026-01","end","2026-02","description","原描述")));
        var probe=new Entry(Kind.PROJECT,"读取项目","项目负责人","2026-01","2026-02","预览","","",false);
        var existing=online.preview("boss",List.of(new Input(probe,"",false))).existing();assertEquals(4,existing.size());
        var inputs=existing.stream().sorted(Comparator.comparingInt(x->x.entry().kind()==Kind.EDUCATION?0:1)).map(row->{var e=row.entry();return new Input(
                new Entry(e.kind(),e.name(),e.role(),e.start(),e.end(),"已确认的更新描述","","",false,e.degree(),e.major(),""),row.id(),false);}).toList();
        var preview=online.preview("boss",inputs);assertTrue(preview.changes().stream().allMatch(c->c.action()==Action.UPDATE),preview.changes().toString());
        String id=batches.create(preview.token()).id();batches.runStep(id);batches.runStep(id);assertEquals(1,saves());
        restart();batches.runStep(id);assertEquals("verified",store.items(id).getFirst().status(),batches.get(id).toString());finish(id);
        assertEquals(4,batches.get(id).verified());assertEquals(4,saves());
        assertEquals("保持论文原值",page.evaluate("()=>JSON.parse(localStorage.entries).find(x=>x.kind==='EDUCATION').thesisTitle"));
        assertEquals("全日制",page.evaluate("()=>JSON.parse(localStorage.entries).find(x=>x.kind==='EDUCATION').educationType"));
    }

    @Test void newEducationSelectsDegreeAndYearsAndPersistsTheActualForm()throws Exception{
        fixture("boss-online-experience.html",BossOnlineExperience.URL);
        var entry=new Entry(Kind.EDUCATION,"示例本科大学","","2019-09","2024-06","原文在校经历","","",false,"本科","建筑学","全日制");
        var preview=online.preview("boss",List.of(new Input(entry,"",false)));assertEquals(Action.ADD,preview.changes().getFirst().action());
        assertEquals("2019",preview.changes().getFirst().after().start());
        String id=batches.create(preview.token()).id();finish(id);assertEquals(1,batches.get(id).verified());assertEquals(1,saves());
    }

    @Test void legacyEducationKeepsItsExistingDegreeCodeWithoutInventingAStudyMode()throws Exception{
        fixture("boss-online-experience.html",BossOnlineExperience.URL);
        page.evaluate("rows=>window.seed(rows)",List.of(Map.of("id",1,"kind","EDUCATION","name","原有本科大学","major","建筑学",
                "degree","本科","educationType","","educationCode","legacy-bachelor","start","2019","end","2024","description","原在校经历")));
        var entry=new Entry(Kind.EDUCATION,"原有本科大学","","2019","2024","已确认在校经历","","",false,"本科","建筑学","");
        var preview=online.preview("boss",List.of(new Input(entry,"education:1",false)));
        String id=batches.create(preview.token()).id();batches.runStep(id);batches.runStep(id);
        assertEquals(1,saves(),batches.get(id).toString());restart();finish(id);
        assertEquals(1,batches.get(id).verified());assertEquals(1,saves());
        assertEquals("",page.evaluate("()=>JSON.parse(localStorage.entries)[0].educationType"));
        assertEquals("legacy-bachelor",page.evaluate("()=>JSON.parse(localStorage.entries)[0].educationCode"));
    }
    @Test void job51FourKindsResumeAfterEducationWasSavedAndDoNotDuplicate()throws Exception{
        fixture("job51-full-resume.html",OnlineResumePortal.JOB51_URL);
        var education=new Entry(Kind.EDUCATION,"示例大学","","2019-09","2024-06","","","",false,"本科","建筑学","全日制");
        var work=new Entry(Kind.WORK,"示例公司","AI产品经理","2025-01","至今","确认职责","","",false);
        var internship=new Entry(Kind.INTERNSHIP,"实习公司","产品实习生","2024-07","2024-09","确认实习职责","","",false);
        var project=new Entry(Kind.PROJECT,"真实项目测试","产品负责人","2026-11","2026-11","确认项目成果","","",false);
        var inputs=List.of(new Input(education,"",false),new Input(work,"",false),new Input(internship,"",false),new Input(project,"",false));
        var preview=online.preview("51job",inputs);assertTrue(preview.changes().stream().allMatch(c->c.action()==Action.ADD),preview.toString());
        String id=batches.create(preview.token()).id();batches.runStep(id);batches.runStep(id);assertEquals(1,saves(),batches.get(id).toString());
        restart();finish(id);assertEquals(4,batches.get(id).verified());assertEquals(4,saves());
        var repeated=online.preview("51job",inputs);assertTrue(repeated.changes().stream().allMatch(c->c.action()==Action.UNCHANGED),repeated.toString());
    }
    @Test void unavailableTypeSwitchIsBlockedBeforeWritingAndTheEducationQueueContinues()throws Exception{
        fixture("boss-online-experience.html",BossOnlineExperience.URL);
        page.evaluate("rows=>window.seed(rows)",List.of(
                Map.of("id",1,"kind","WORK","name","原有公司","role","产品实习生","industry","软件服务","start","2025-01","end","2025-03","description","原文保留"),
                Map.of("id",2,"kind","EDUCATION","name","示例大学","major","建筑设计","degree","硕士","educationType","全日制","start","2024","end","2025","description","原教育经历")));
        var internship=new Entry(Kind.INTERNSHIP,"原有公司","产品实习生","2025-01","2025-03","已确认职责","","",false);
        var education=new Entry(Kind.EDUCATION,"示例大学","","2024","2025","已确认教育经历","","",false,"硕士","建筑设计","");
        var inputs=List.of(new Input(internship,"work:1",false),new Input(education,"education:2",false));
        page.evaluate("()=>localStorage.noTypeSwitch='1'");
        var blocked=online.preview("boss",inputs);assertEquals(Action.BLOCKED,blocked.changes().getFirst().action());
        assertTrue(blocked.changes().getFirst().message().contains("类型切换"));assertEquals(0,saves());
        assertEquals(0,page.locator(".item-form").count());
        page.evaluate("()=>localStorage.removeItem('noTypeSwitch')");
        var approved=online.preview("boss",inputs);assertEquals(Action.UPDATE,approved.changes().getFirst().action());
        String id=batches.create(approved.token()).id();
        page.evaluate("()=>localStorage.noTypeSwitch='1'");
        for(int n=0;n<20&&!OnlineExperienceTaskStore.TERMINAL.contains(batches.get(id).status());n++)batches.runStep(id);
        assertEquals("completed_with_issues",batches.get(id).status(),batches.get(id).toString());
        assertEquals(1,batches.get(id).blocked());assertEquals(1,batches.get(id).verified());assertEquals(1,saves());
        assertEquals("原文保留",page.evaluate("()=>JSON.parse(localStorage.entries).find(x=>x.id===1).description"));
    }
}
