package com.getjobs.application.service;

import com.getjobs.application.service.OnlineExperienceService.*;
import com.getjobs.worker.online.*;
import com.microsoft.playwright.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="GETJOBS_BROWSER_TEST",matches="1")
class Job51FullOnlineExperienceTest {
    static Playwright playwright;static Browser browser;Page page;OnlineExperienceService.Workflow workflow;
    @BeforeAll static void start(){System.setProperty("playwright.cli.dir",Path.of("build/patchright-driver").toAbsolutePath().toString());
        playwright=Playwright.create();browser=playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true));}
    @AfterAll static void stop(){browser.close();playwright.close();}
    @BeforeEach void setup()throws Exception{
        page=browser.newPage();String html=Files.readString(Path.of("src/test/fixtures/job51-full-resume.html"));
        page.route("**/*",r->{if(r.request().url().equals(OnlineResumePortal.JOB51_URL))r.fulfill(new Route.FulfillOptions().setContentType("text/html; charset=UTF-8").setBody(html));else r.abort();});
        page.navigate(OnlineResumePortal.JOB51_URL);var portal=new OnlineResumePortal("51job","51job",OnlineResumePortal.JOB51_URL,page);
        workflow=new OnlineExperienceService.Workflow(()->new Job51FullOnlineExperience(portal),OnlineExperienceService::job51Changes,"51job","");
    }
    @AfterEach void close(){page.close();}
    int saves(){return((Number)page.evaluate("()=>Number(localStorage.saves||0)")).intValue();}
    static Entry education(){return new Entry(Kind.EDUCATION,"示例大学","","2019-09","2024-06","保留在源简历的在校经历","","",false,"本科","建筑学","全日制");}
    static Entry work(Kind kind,String name,String start,String end){return new Entry(kind,name,kind==Kind.INTERNSHIP?"产品实习生":"AI产品经理",start,end,"已确认的本人职责","","",false);}

    @Test void createsAllFourKindsFromAnEmptyResumeAndARepeatDoesNotDuplicateThem(){
        var entries=List.of(new Input(education(),"",false),new Input(work(Kind.WORK,"示例公司","2025-01","至今"),"",false),
                new Input(work(Kind.INTERNSHIP,"示例实习公司","2024-07","2024-09"),"",false),
                new Input(new Entry(Kind.PROJECT,"示例项目","产品负责人","2026-11","2026-11","项目原文","交付成果","",false),"",false),
                new Input(new Entry(Kind.PROJECT,"第二个项目","产品负责人","2026-10","2026-11","第二个项目的原文","","",false),"",false));
        for(Input input:entries){var p=workflow.preview(List.of(input));assertEquals(Action.ADD,p.changes().getFirst().action(),p.changes().toString());
            var staged=workflow.stage(p.token(),0);assertEquals("ready_to_save",staged.status(),input.entry().kind()+" "+input.entry().name()+" after "+saves()+" saves: "+staged);
            var saved=workflow.save(p.token(),0);assertEquals("verified",saved.status(),saved.toString());}
        assertEquals(5,saves());var repeated=workflow.preview(entries);
        assertTrue(repeated.changes().stream().allMatch(c->c.action()==Action.UNCHANGED),repeated.changes().toString());assertEquals(5,repeated.existing().size());
        assertTrue(repeated.existing().stream().filter(x->x.entry().kind()==Kind.PROJECT).findFirst().orElseThrow().entry().description().contains("项目角色：产品负责人"));
    }
    @Test void updatesMetadataAndInternshipWithANewContentIdWhilePreservingPrivacy(){
        page.evaluate("rows=>seed(rows)",List.of(Map.of("kind","WORK","name","原有公司","role","产品经理","start","2025-01","end","2025-03","description","原文","privacy",true)));
        var probe=workflow.preview(List.of(new Input(work(Kind.WORK,"原有公司","2025-01","2025-03"),"",false)));
        var old=probe.existing().getFirst();var changed=work(Kind.INTERNSHIP,"修改后的公司","2025-04","2025-07");
        var p=workflow.preview(List.of(new Input(changed,old.id(),false)));assertEquals(Action.UPDATE,p.changes().getFirst().action());
        var staged=workflow.stage(p.token(),0);assertEquals("ready_to_save",staged.status(),staged.toString());
        var saved=workflow.save(p.token(),0);assertEquals("verified",saved.status(),saved.toString());
        var after=workflow.preview(List.of(new Input(changed,"",false)));assertNotEquals(old.id(),after.existing().getFirst().id());
        assertEquals(Action.UNCHANGED,after.changes().getFirst().action());assertEquals(true,page.evaluate("()=>JSON.parse(localStorage.fullRows)[0].privacy"));
    }
    @Test void updatingWorkMetadataPreservesAnExistingPartTimeContract(){
        page.evaluate("rows=>seed(rows)",List.of(Map.of("kind","WORK","name","原有公司","role","产品经理","start","2025-01","end","2025-03","description","原文","workType","1")));
        var initial=workflow.preview(List.of(new Input(work(Kind.WORK,"原有公司","2025-01","2025-03"),"",false)));
        var changed=work(Kind.WORK,"更新名称","2025-01","2025-03");var p=workflow.preview(List.of(new Input(changed,initial.existing().getFirst().id(),false)));
        assertEquals("ready_to_save",workflow.stage(p.token(),0).status());assertEquals("verified",workflow.save(p.token(),0).status());
        assertEquals("1",page.evaluate("()=>JSON.parse(localStorage.fullRows)[0].workType"));
    }
    @Test void yearOnlyEducationIsReportedBeforeAnyWebsiteWrite(){
        var e=new Entry(Kind.EDUCATION,"示例大学","","2019","2024","","","",false,"本科","建筑学","全日制");
        var p=workflow.preview(List.of(new Input(e,"",false)));assertEquals(Action.BLOCKED,p.changes().getFirst().action());
        assertTrue(p.changes().getFirst().message().contains("实际起止年月"));assertEquals(0,saves());
    }
    @Test void changingAnUnselectedPrivacyFieldPreventsSaving(){
        var p=workflow.preview(List.of(new Input(education(),"",false)));assertEquals("ready_to_save",workflow.stage(p.token(),0).status());
        page.locator("input[name=privacy]").check();var result=workflow.save(p.token(),0);
        assertEquals("stale_form",result.status(),result.toString());assertEquals(0,saves());
    }
}
