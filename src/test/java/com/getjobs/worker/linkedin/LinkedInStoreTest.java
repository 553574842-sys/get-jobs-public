package com.getjobs.worker.linkedin;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import org.springframework.web.server.ResponseStatusException;
import java.nio.file.Path;
import java.time.*;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class LinkedInStoreTest {
    @TempDir Path directory;
    @Test void persistsAnswersDailyQuotaAndAmbiguousSubmissionAcrossRestartAndMidnight() {
        var source = new SQLiteDataSource(); source.setUrl("jdbc:sqlite:" + directory.resolve("jobs.db"));
        Clock firstDay = Clock.fixed(Instant.parse("2026-10-21T15:59:00Z"), ZoneId.of("Asia/Shanghai"));
        var store = new LinkedInStore(source, new ObjectMapper(), directory, firstDay);
        assertTrue(store.settings().keywords().isBlank());
        assertFalse(store.settings().autoSubmit());
        store.save(new LinkedInStore.Settings("AI Product Manager", "London", 1, false, Map.of(" Work Authorization * ", "Yes")));
        assertEquals("Yes", store.settings().answers().get("work authorization"));
        store.beginSubmission("100", "AI PM", "https://www.linkedin.com/jobs/view/100/", 1);
        assertTrue(store.unresolved());
        assertEquals(0, store.successfulToday());
        assertThrows(ResponseStatusException.class, () -> store.beginSubmission("200", "Other", "url", 1));
        var restarted = new LinkedInStore(source, new ObjectMapper(), directory, firstDay);
        assertTrue(restarted.shouldSkip("100"));
        restarted.record("100", "AI PM", "url", "submit_unconfirmed", "Need to check");
        Clock tomorrow = Clock.offset(firstDay, Duration.ofMinutes(2));
        var nextDay = new LinkedInStore(source, new ObjectMapper(), directory, tomorrow);
        nextDay.reconcile("100", true);
        assertEquals(0, nextDay.successfulToday());
        assertEquals(1, restarted.successfulToday());
        assertFalse(nextDay.unresolved());
        assertThrows(ResponseStatusException.class, () -> restarted.beginSubmission("200", "Other", "url", 1));
        nextDay.beginSubmission("200", "Other", "url", 1);
        nextDay.reconcile("200", false);
        assertFalse(nextDay.shouldSkip("200"));
        assertEquals(0, nextDay.successfulToday());
    }
}
