package com.getjobs.worker.service;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ProductTechPolicyTest {
    private static final String JD="负责智能体产品设计、用户调研、产品规划和功能迭代，结合用户反馈建立大模型评测体系。";
    @Test void allEmployersKeepsRoleAndWorkChecks(){
        assertTrue(ProductTechPolicy.matchesWork("AI Agent 产品经理",JD+"字节跳动外包驻场，全员飞书办公"));
        assertTrue(ProductTechPolicy.matchesWork("AI Native 产品经理",JD+"银行系统"));
        assertFalse(ProductTechPolicy.matchesWork("AI销售",JD));
        assertFalse(ProductTechPolicy.matchesWork("AI产品经理",""));
    }
    @Test void directAndEvidence(){
        assertTrue(ProductTechPolicy.accepts("美团","","Agent 产品经理",JD));
        assertTrue(ProductTechPolicy.accepts("新品牌","自主研发机器人产品","智能硬件产品经理",JD));
        assertFalse(ProductTechPolicy.accepts("某科技公司","旗下产品","AI产品经理",JD));
        assertFalse(ProductTechPolicy.accepts("通用科技","计算机软件","AI产品经理",JD));
    }
    @Test void requireVerifiedOwnership(){
        assertFalse(ProductTechPolicy.forbidden("新品牌",""));
        for(String source:new String[]{"公司自研AI产品","我们自主研发的智能平台"}){
            var intro=ProductTechPolicy.evidence("","",source+JD);
            assertTrue(ProductTechPolicy.accepts("新品牌",intro,"AI产品经理",source+JD));
            assertFalse(ProductTechPolicy.accepts("新品牌",intro+"外包","AI产品经理",JD));
        }
        assertFalse(ProductTechPolicy.company("新品牌",ProductTechPolicy.evidence("","","有自研产品经验优先")));
        assertTrue(ProductTechPolicy.company("新品牌",ProductTechPolicy.evidence("","旗下产品",JD)));
        assertTrue(ProductTechPolicy.forbidden("新品牌","字节跳动旗下产品"));
    }
    @Test void exclusionsOverrideBrand(){
        for(String n:new String[]{"字节跳动","Tik Tok","豆包","抖音","人力资源公司","美团外包"})
            assertFalse(ProductTechPolicy.accepts(n,"自有产品","AI产品经理",JD));
        for(String j:new String[]{"",JD+"负责系统集成",JD+"驻场",JD+"客户定制",JD+"派遣至字节",JD+"银行核心系统"})
            assertFalse(ProductTechPolicy.accepts("小米","","AI产品经理",j));
        assertFalse(ProductTechPolicy.accepts("小米","","AI售前产品经理",JD));
        assertFalse(ProductTechPolicy.accepts("小米","","产品运营",JD));
    }
}