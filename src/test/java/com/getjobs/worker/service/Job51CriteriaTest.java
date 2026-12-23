package com.getjobs.worker.service;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class Job51CriteriaTest {
    @Test void aiTitlesRespectTheSameLocationAndSalary(){
        var rule=new JobSearchCriteria(List.of("AI产品经理"),"北京",15000,25000,List.of("51job"));
        for(String title:List.of("AI产品经理","产品经理（AI应用方向）","AI搜索产品经理","人工智能方案产品经理","Agent 评测产品经理","大模型产品经理")){
            assertTrue(JobSearchCriteria.matches51Title(title,"AI产品经理"));
            assertNull(rule.exclusion51(title,"北京·朝阳区","2-4万·14薪"));
            assertNotNull(rule.exclusion51(title,"上海","2-4万"));
            assertNotNull(rule.exclusion51(title,"北京","3-5万"));
        }
        for(String title:List.of("产品经理","AI产品运营","Agent开发","Retail产品经理","销售经理","AI研究员"))
            assertNotNull(rule.exclusion51(title,"北京","2-4万"));
    }
}
