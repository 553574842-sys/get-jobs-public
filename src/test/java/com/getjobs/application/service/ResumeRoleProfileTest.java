package com.getjobs.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class ResumeRoleProfileTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void filtersInvalidLinksAndCountsDistinctEmployersForCommonAbilities() {
        var result = ResumeRoleProfile.parse(json, "AI产品经理", """
                {"jobs":[
                  {"id":1,"title":"AI产品经理","company":"示例甲","url":"https://www.liepin.com/job/123.shtml","requirements":["核对产品需求"]},
                  {"id":2,"title":"AI产品经理","company":"示例乙","url":"https://www.zhaopin.com/jobdetail/CC123.htm","requirements":["整理产品需求"]},
                  {"id":3,"title":"AI产品经理","company":"示例甲","url":"https://www.zhipin.com/job_detail/a.html","requirements":["做方案复盘"]},
                  {"id":4,"title":"AI产品经理","company":"示例丙","url":"https://www.liepin.com/career/AIchanpinjingli/","requirements":["做方案复盘"]}
                ],"abilities":[
                  {"name":"需求梳理","description":"将需求拆成可核验的交付项","sources":[1,2,2,99]},
                  {"name":"复盘","description":"核对原型反馈","sources":[1,3,4]}
                ],"notes":""}
                """);
        assertEquals(3, result.jobs().size());
        assertEquals(3, result.platforms().size());
        assertEquals(1, result.abilities().size());
        assertEquals(2, result.abilities().getFirst().employers());
        assertEquals("需求梳理", result.abilities().getFirst().name());
        assertEquals(2, result.abilities().getFirst().sources().size());
    }

    @Test void handlesNoEvidenceAndRejectsInvalidResponses() {
        assertTrue(ResumeRoleProfile.parse(json, "数据分析师",
                "{\"jobs\":[],\"abilities\":[],\"notes\":\"详情不可读\"}").jobs().isEmpty());
        assertEquals("", ResumeRoleProfile.platform("https://liepin.com.example.com/job/123.shtml"));
        assertEquals("", ResumeRoleProfile.platform("https://www.linkedin.com/jobs/search/"));
        assertEquals("LinkedIn", ResumeRoleProfile.platform("https://cn.linkedin.com/jobs/view/operator-123"));
        assertThrows(ResponseStatusException.class, () -> ResumeRoleProfile.parse(json, "数据分析师", "{}"));
    }
}
