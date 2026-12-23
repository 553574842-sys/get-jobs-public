package com.getjobs.worker;

import com.getjobs.worker.utils.JobUtils;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class RequestedTitleTest {
    @org.junit.jupiter.api.Test
    void verificationLimitIsOptionalAndStopsAtConfirmedCount() {
        String previous = System.getProperty("getjobs.delivery.max-success");
        try {
            System.clearProperty("getjobs.delivery.max-success"); assertFalse(JobUtils.reachedDeliveryLimit(100));
            System.setProperty("getjobs.delivery.max-success", "1");
            assertFalse(JobUtils.reachedDeliveryLimit(0)); assertTrue(JobUtils.reachedDeliveryLimit(1));
        } finally {
            if (previous == null) System.clearProperty("getjobs.delivery.max-success"); else System.setProperty("getjobs.delivery.max-success", previous);
        }
    }
    @ParameterizedTest
    @CsvSource({"AI 产品经理,ai产品经理,true", "AI智能体产品经理,ai产品经理,true", "产品经理（AI方向）,ai产品经理,true",
            "AI应用工程师,ai产品经理,false", "Regulatory Affairs Manager,ai产品经理,false", "产品经理,ai产品经理,false",
            "后端开发（Java）,Java后端,true"})
    void filtersUnrelatedRecommendations(String title, String keyword, boolean expected) {
        assertEquals(expected, JobUtils.matchesRequestedTitle(title, keyword));
    }
}
