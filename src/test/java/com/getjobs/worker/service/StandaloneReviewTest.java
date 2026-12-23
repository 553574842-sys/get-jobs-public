package com.getjobs.worker.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;
class StandaloneReviewTest {
    @Test void lostReceiptSurvivesRestartAndManualReviewDoesNotResend(){
        try(var data=new SingleConnectionDataSource("jdbc:sqlite::memory:",true)){
            var json=new ObjectMapper();var tasks=new DeliveryTaskStore(data,json);tasks.initialize();
            new JdbcTemplate(data).execute("CREATE TABLE one_click_flows(stage TEXT,value_json TEXT,updated_at TEXT)");
            var s=new DeliveryAttemptStore(data,json,tasks);s.initialize();
            assertTrue(s.begin("51job","1","role","company",""));
            var r=new DeliveryAttemptStore(data,json,tasks);r.initialize();
            assertEquals(1,r.standalonePending().size());
            assertFalse(r.begin("51job","1","role","company",""));
            assertThrows(IllegalArgumentException.class,()->r.resolveStandalone("51job","1","allow_retry"));
            r.resolveStandalone("51job","1","not_sent");
            assertTrue(r.standalonePending().isEmpty());assertFalse(r.begin("51job","1","role","company",""));
            assertThrows(IllegalStateException.class,()->r.resolveStandalone("51job","1","sent"));
        }
    }
}
