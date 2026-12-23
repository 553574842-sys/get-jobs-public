package com.getjobs.worker.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;
class DeliveryAttemptStoreTest {
    @Test void oneMissingReceiptAllowsNextJobButNeverRepeatsAndStreakSurvivesRestart(){
        try(var data=new SingleConnectionDataSource("jdbc:sqlite::memory:",true)){
            var json=new ObjectMapper();var tasks=new DeliveryTaskStore(data,json);tasks.initialize();
            new JdbcTemplate(data).execute("CREATE TABLE one_click_flows(stage TEXT,value_json TEXT,updated_at TEXT)");
            var store=new DeliveryAttemptStore(data,json,tasks);store.initialize();
            for(int i=1;i<=3;i++){
                String id="job"+i;
                assertTrue(store.begin("51job",id,"AI产品经理","示例企业",""));
                assertEquals(i-1,store.consecutiveUnconfirmed51());
                store.uncertain("51job",id,"待核验");
                assertFalse(store.begin("51job",id,"AI产品经理","示例企业",""));
                assertEquals(i,new DeliveryAttemptStore(data,json,tasks).consecutiveUnconfirmed51());
            }
            store.confirmed("51job","job1","回读");
            assertEquals(2,store.consecutiveUnconfirmed51());
            store.confirmed("51job","job3","回读");
            assertEquals(0,store.consecutiveUnconfirmed51());
        }
    }
    @Test void explicitGraduateCohortIsCheckedAgainstTheBoundEducation()throws Exception{
        try(var data=new SingleConnectionDataSource("jdbc:sqlite::memory:",true)){
            var json=new ObjectMapper();var tasks=new DeliveryTaskStore(data,json);tasks.initialize();var db=new JdbcTemplate(data);
            db.execute("CREATE TABLE one_click_flows(stage TEXT,value_json TEXT,updated_at TEXT)");
            db.update("INSERT INTO one_click_flows VALUES('running',?,'now')","""
                {"platforms":[{"platform":"boss","material":{"entries":[{"entry":{"kind":"EDUCATION","end":"2025-12"}},{"entry":{"kind":"EDUCATION","end":"2024-06"}}]}}]}
                """);
            var store=new DeliveryAttemptStore(data,json,tasks);store.initialize();assertNotNull(store.graduationExclusion("boss","AI产品经理-2027届校园招聘"));
            assertNull(store.graduationExclusion("boss","AI产品经理-2025届"));assertNull(store.graduationExclusion("boss","AI产品经理"));assertNull(store.graduationExclusion("boss","2027届及往届"));
            db.update("UPDATE one_click_flows SET value_json=replace(value_json,'2025-12','2025')");assertNotNull(store.graduationExclusion("boss","2027届校园招聘"));
            assertFalse(store.begin("boss","new","2027届校园招聘","企业","url"));assertTrue(store.list().isEmpty());
        }
    }
    @Test void interruptedSendIsNotRepeatedAndTheReceiptSurvivesStoreRecreation(){
        try(var data=new SingleConnectionDataSource("jdbc:sqlite::memory:",true)){
            var json=new ObjectMapper();var tasks=new DeliveryTaskStore(data,json);tasks.initialize();
            new JdbcTemplate(data).execute("CREATE TABLE one_click_flows(stage TEXT,value_json TEXT,updated_at TEXT)");
            var store=new DeliveryAttemptStore(data,json,tasks);store.initialize();
            assertTrue(store.begin("51job","123","AI产品经理","公司","https://example.test/job/123"));
            assertFalse(new DeliveryAttemptStore(data,json,tasks).begin("51job","123","AI产品经理","公司","https://example.test/job/123"));
            store.uncertain("51job","123","待核验");assertEquals("needs_review",store.list().getFirst().phase());
            store.confirmed("51job","123","岗位按钮已投递");var restarted=new DeliveryAttemptStore(data,json,tasks);
            assertEquals("confirmed",restarted.list().getFirst().phase());assertFalse(restarted.begin("51job","123","AI产品经理","公司","https://example.test/job/123"));
        }
    }
}
