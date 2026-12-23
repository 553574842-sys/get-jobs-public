package com.getjobs.worker.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

class BossDailyQuotaTest {
    @TempDir Path directory;
    private static final LocalDate FIRST_DAY = LocalDate.of(2026, 10, 21);

    private BossDailyQuota quota(SQLiteDataSource source, String instant) {
        return new BossDailyQuota(source, 150, 10, FIRST_DAY,
                Clock.fixed(Instant.parse(instant), ZoneId.of("Asia/Shanghai")));
    }

    @Test
    void keepsDailyCountAcrossRestartAndResetsAtBeijingDateBoundary() throws Exception {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("quota.db"));
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE boss_data(delivery_status TEXT,created_at TEXT,updated_at TEXT)");
            for (int i = 0; i < 149; i++) statement.execute("INSERT INTO boss_data VALUES('已投递','2026-10-20T11:00:00','2026-10-21T10:00:00')");
            statement.execute("INSERT INTO boss_data VALUES('已投递','2026-10-20T11:00:00','2026-10-20T11:00:00')");
            statement.execute("INSERT INTO boss_data VALUES('投递失败','2026-10-21T11:00:00','2026-10-21T11:00:00')");
        }
        var beforeStart = quota(source, "2026-10-21T01:59:59Z");
        assertNotNull(beforeStart.startRestriction());
        var atStart = quota(source, "2026-10-21T02:00:00Z");
        assertEquals(149, atStart.successfulToday());
        assertNull(atStart.startRestriction());
        atStart.recordSuccess();
        assertEquals(150, atStart.successfulToday());
        assertTrue(atStart.shouldStop(FIRST_DAY));
        var restarted = quota(source, "2026-10-21T08:00:00Z");
        assertEquals(150, restarted.successfulToday());
        assertNotNull(restarted.startRestriction());
        var afterMidnight = quota(source, "2026-10-21T16:00:00Z");
        assertEquals(LocalDate.of(2026, 10, 22), afterMidnight.today());
        assertEquals(0, afterMidnight.successfulToday());
        assertTrue(afterMidnight.shouldStop(FIRST_DAY));
        assertNotNull(afterMidnight.startRestriction());
        assertNull(quota(source, "2026-10-22T02:00:00Z").startRestriction());
        assertNotNull(quota(source, "2026-10-20T14:00:00Z").startRestriction());
    }

    @Test
    void unlimitedPolicyStillReportsOnlyConfirmedSuccessesForToday() throws Exception {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("unlimited.db"));
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE boss_data(delivery_status TEXT,created_at TEXT,updated_at TEXT)");
            statement.execute("INSERT INTO boss_data VALUES('已投递','2026-10-20T11:00:00','2026-10-21T10:00:00')");
            statement.execute("INSERT INTO boss_data VALUES('已投递','2026-10-21T11:00:00',NULL)");
            statement.execute("INSERT INTO boss_data VALUES('未投递','2026-10-21T11:00:00','2026-10-21T11:00:00')");
            statement.execute("INSERT INTO boss_data VALUES('已投递','2026-10-20T11:00:00','2026-10-20T11:00:00')");
        }
        var uncapped = new BossDailyQuota(source, 0, 0, FIRST_DAY,
                Clock.fixed(Instant.parse("2026-10-21T02:00:00Z"), ZoneId.of("Asia/Shanghai")));
        assertEquals(2, uncapped.successfulToday());
        assertEquals(2, uncapped.status().get("dailySuccessfulCount"));
        assertNull(uncapped.startRestriction());
        assertFalse(uncapped.shouldStop(FIRST_DAY));
        uncapped.recordSuccess(); // Unlimited mode counts persisted deliveries, not attempted callbacks.
        assertEquals(2, uncapped.successfulToday());
    }

    @Test
    void failsClosedOnUnreadableCountsAndLeavesUnconfiguredInstallationsUnrestricted() throws Exception {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("incomplete.db"));
        assertThrows(IllegalStateException.class, () -> quota(source, "2026-10-21T02:00:00Z").startRestriction());
        BossDailyQuota disabled = new BossDailyQuota(null, 0, 0, FIRST_DAY, Clock.systemUTC());
        assertNull(disabled.startRestriction());
        assertFalse(disabled.shouldStop(FIRST_DAY));
        assertEquals(0, disabled.successfulToday());
    }
}
