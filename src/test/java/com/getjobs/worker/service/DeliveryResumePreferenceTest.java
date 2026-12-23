package com.getjobs.worker.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class DeliveryResumePreferenceTest {
    @TempDir Path directory;
    @Test void theExplicitAttachmentSurvivesARecreatedServiceWithoutChangingTheSiteDefault() {
        Path file = directory.resolve("resume-name.txt");
        var first = new DeliveryResumePreference(file);
        assertNull(first.resolve(null));
        assertEquals("测试候选人_AI产品经理.pdf", first.resolve("测试候选人_AI产品经理.pdf"));
        assertEquals("测试候选人_AI产品经理.pdf", new DeliveryResumePreference(file).resolve(null));
        assertNull(first.resolve(""));
        assertNull(new DeliveryResumePreference(file).resolve(null));
    }
}
