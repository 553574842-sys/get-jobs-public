package com.getjobs.worker.service;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class DeliveryCompanyFilterTest {
 @Test void rejectsAliasesAndHiddenEmployers(){
    for(String company:new String[]{"字 节跳动","Ｂｙｔｅ－Ｄａｎｃｅ","Tik Tok","抖音","火山引擎","飞书",null,"保密"})
        assertTrue(DeliveryCompanyFilter.excluded(company,"产品经理"));
    assertTrue(DeliveryCompanyFilter.excluded("平台","外派字节"));
    assertFalse(DeliveryCompanyFilter.excluded("示例科技","AI产品经理"));
 }
}