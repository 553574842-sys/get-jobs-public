package com.getjobs.worker;

import com.getjobs.application.service.*;
import com.getjobs.application.entity.LiepinEntity;
import com.getjobs.worker.boss.*;
import com.getjobs.worker.job51.*;
import com.getjobs.worker.liepin.*;
import com.getjobs.worker.zhilian.*;
import com.getjobs.worker.service.JobSearchCriteria;
import com.getjobs.worker.utils.Job;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="GETJOBS_BROWSER_TEST",matches="1")
class UnifiedDeliveryScopeTest {
    Playwright playwright;Browser browser;Page page;
    JobSearchCriteria scope=new JobSearchCriteria(List.of("AI产品经理"),"北京",15000,30000,List.of("boss","51job","liepin","zhilian"));
    @BeforeEach void open(){
        System.setProperty("playwright.cli.dir",Path.of("build/patchright-driver").toAbsolutePath().toString());
        playwright=Playwright.create();browser=playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true));
        page=browser.newPage();page.setDefaultTimeout(2000);
    }
    @AfterEach void close(){if(browser!=null)browser.close();if(playwright!=null)playwright.close();}
    void notSent(){assertNull(page.locator("body").getAttribute("data-sent"));}
    @Test void bossRejectsAnOutOfCityJobBeforeOpeningOrSending(){
        var worker=new Boss(null,null,null);worker.setConfig(new BossConfig());worker.setPage(page);worker.setUnifiedCriteria(scope);
        Job job=new Job();job.setJobName("AI产品经理");job.setJobArea("上海");job.setSalary("20-30K");
        assertFalse((boolean)ReflectionTestUtils.invokeMethod(worker,"resumeSubmission","AI产品经理",job));
        assertEquals(1,browser.contexts().getFirst().pages().size());
    }
    @Test void job51SendsOnlyTheSingleEligibleCardAndDoesNotClickUnknownOrOutOfScopeCards(){
        page.setContent("""
            <div class="joblist-item"><div class="joblist-item-job" sensorsdata='{"jobId":101,"jobSalary":"20-30K","jobArea":"上海"}'></div><b class="jname">AI产品经理</b><b class="cname">公司一</b><button class="apply" onclick="document.body.dataset.sent='outside'">投递</button></div>
            <div class="joblist-item"><div class="joblist-item-job" sensorsdata='{"jobId":102,"jobSalary":"面议","jobArea":"北京"}'></div><b class="jname">AI产品经理</b><b class="cname">公司二</b><button class="apply" onclick="document.body.dataset.sent='unknown'">投递</button></div>
            <div class="joblist-item"><div class="joblist-item-job" sensorsdata='{"jobId":103,"jobSalary":"20-30K","jobArea":"北京"}'></div><b class="jname">AI产品经理</b><b class="cname">公司三</b><button class="apply" onclick="this.innerText='已投递'">投递</button></div>
            """);
        var service=mock(Job51Service.class);var worker=new Job51(service);var config=new Job51Config();config.setKeywords(List.of("AI产品经理"));
        worker.setConfig(config);worker.setPage(page);worker.setUnifiedCriteria(scope);
        assertTrue((boolean)ReflectionTestUtils.invokeMethod(worker,"deliverCurrentPage"));notSent();
        verify(service).markDelivered(103L);verify(service,never()).markDelivered(101L);verify(service,never()).markDelivered(102L);
    }
    @Test void job51DoesNotUseUncheckedLegacyBulkApply(){
        page.setContent("<div class='ick'>选择</div><button class='all_apply' onclick=\"document.body.dataset.sent='bulk'\">一键投递</button>");
        var worker=new Job51(mock(Job51Service.class));worker.setPage(page);worker.setUnifiedCriteria(scope);
        assertFalse((boolean)ReflectionTestUtils.invokeMethod(worker,"deliverCurrentPage"));notSent();assertNotNull(worker.getStopReason());
    }
    @Test void liepinDoesNotApplyUsingMetadataFromADifferentCard(){
        page.setContent("<div class='jobCardPcContainer' data-tlg-ext='%7B%22jobId%22%3A%22202%22%7D'><button onclick=\"document.body.dataset.sent='wrong-id'\">聊一聊</button></div>");
        var worker=new Liepin();worker.setPage(page);worker.setUnifiedCriteria(scope);var config=new LiepinConfig();config.setKeywords(List.of("AI产品经理"));worker.setConfig(config);
        ReflectionTestUtils.setField(worker,"liepinService",mock(LiepinService.class));
        @SuppressWarnings("unchecked") var records=(List<LiepinEntity>)ReflectionTestUtils.getField(worker,"lastApiEntities");
        var record=new LiepinEntity();record.setJobId(101L);record.setJobTitle("AI产品经理");record.setCompName("公司一");record.setJobArea("北京");record.setJobSalaryText("20-30K");records.add(record);
        assertFalse((boolean)ReflectionTestUtils.invokeMethod(worker,"submitJob"));notSent();assertTrue(worker.getStopReason().contains("编号"));
    }
    @ParameterizedTest @ValueSource(booleans={true,false})
    void liepinBothLayoutsRejectOutOfCityBeforeOpeningChat(boolean split){
        page.setContent(split?"""
            <div id="lp-search-job-list"><div class="search-job-card" data-tlg-ext='%7B%22jobId%22%3A%22101%22%7D' onclick="document.body.dataset.sent='chat'"><span class="search-job-card-name-text">AI产品经理</span><span class="search-job-card-comp-name">公司一</span></div></div>
            """:"<div class='jobCardPcContainer'><button onclick=\"document.body.dataset.sent='chat'\">聊一聊</button></div>");
        var worker=new Liepin();worker.setPage(page);worker.setUnifiedCriteria(scope);var config=new LiepinConfig();config.setKeywords(List.of("AI产品经理"));worker.setConfig(config);
        var service=mock(LiepinService.class);ReflectionTestUtils.setField(worker,"liepinService",service);
        @SuppressWarnings("unchecked") var records=(List<LiepinEntity>)ReflectionTestUtils.getField(worker,"lastApiEntities");
        var record=new LiepinEntity();record.setJobId(101L);record.setJobTitle("AI产品经理");record.setCompName("公司一");record.setJobArea("上海");record.setJobSalaryText("20-30K");records.add(record);
        assertTrue((boolean)ReflectionTestUtils.invokeMethod(worker,split?"submitSplitJobs":"submitJob"));notSent();verify(service,never()).markDelivered(anyLong());
    }
    @ParameterizedTest @ValueSource(booleans={true,false})
    void zhilianBothLayoutsRejectOutOfCityBeforeAnyApply(boolean split){
        page.setContent(split?"""
            <div class="job-list-panel"><div class="job-card"><a class="job-card__name" href="/jobdetail/CC01J01.htm">AI产品经理</a><b class="job-card__company-name">公司一</b><span class="job-card__location">上海</span><span class="job-card__salary">20-30K</span></div></div>
            <div class="job-detail-summary"><button onclick="document.body.dataset.sent='apply'">立即投递</button></div>
            """:"""
            <div class="joblist-box__item"><a class="jobinfo__name" href="/jobdetail/CC01J01.htm">AI产品经理</a><p class="jobinfo__salary">20-30K</p><div class="jobinfo__other-info"><div class="jobinfo__other-info-item"><span>上海</span></div></div><div class="companyinfo__name">公司一</div><button class="collect-and-apply__btn" onclick="document.body.dataset.sent='apply'">立即投递</button></div>
            """);
        var service=mock(ZhilianService.class);var worker=new ZhiLian(service);worker.setPage(page);worker.setUnifiedCriteria(scope);var config=new ZhilianConfig();config.setKeywords(List.of("AI产品经理"));worker.setConfig(config);
        if(split)ReflectionTestUtils.invokeMethod(worker,"deliverSplitSearch");else assertTrue((boolean)ReflectionTestUtils.invokeMethod(worker,"deliverCurrentPage","AI产品经理"));
        notSent();
    }
    @Test void zhilianDoesNotUseUncheckedSimilarJobBulkApply(){
        page.setContent("<div class='applied-select-all'><input type='checkbox'><button onclick=\"document.body.dataset.sent='similar'\">一键投递</button></div>");
        var worker=new ZhiLian(mock(ZhilianService.class));worker.setUnifiedCriteria(scope);
        ReflectionTestUtils.invokeMethod(worker,"deliverSimilarJobs",page);notSent();assertFalse(page.locator("input").isChecked());
    }
}
