package com.getjobs.worker.boss;
import com.microsoft.playwright.Response;
import com.getjobs.worker.service.JobSearchCriteria;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class BossListPreflightTest {
    @Test void onlyKnownNativeListRecordsCanSkipAnOutOfRangeJob(){
        var boss=new Boss(null,null,null);boss.setUnifiedCriteria(new JobSearchCriteria(List.of("AI产品经理"),"北京",15000,25000,List.of("boss")));
        var response=mock(Response.class);when(response.url()).thenReturn("https://www.zhipin.com/wapi/zpgeek/pc/recommend/job/list.json");
        when(response.text()).thenReturn("""
            {"zpData":{"jobList":[{"encryptJobId":"high","jobName":"AI产品经理","salaryDesc":"30-50K","cityName":"北京"},{"encryptJobId":"fit","jobName":"AI产品经理","salaryDesc":"15-25K","cityName":"北京"},{"encryptJobId":"incomplete","jobName":"AI产品经理"}]}}
            """);
        ReflectionTestUtils.invokeMethod(boss,"readNativeJobList",response);
        assertNotNull(boss.listedExclusion("/job_detail/high.html"));assertNull(boss.listedExclusion("/job_detail/fit.html"));
        assertNull(boss.listedExclusion("/job_detail/incomplete.html"));assertNull(boss.listedExclusion("/job_detail/unknown.html"));
    }
}
