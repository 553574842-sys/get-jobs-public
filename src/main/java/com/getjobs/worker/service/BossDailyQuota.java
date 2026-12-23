package com.getjobs.worker.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;

/** Persistent daily successful greetings; all dates use Beijing time. */
@Service
public class BossDailyQuota {
    private final DataSource dataSource;
    private final int limit;
    private final int startHour;
    private final LocalDate scheduleFrom;
    private final Clock clock;

    @Autowired
    public BossDailyQuota(DataSource dataSource,
            @Value("${getjobs.boss.daily-success-limit:0}") int limit,
            @Value("${getjobs.boss.daily-start-hour:0}") int startHour,
            @Value("${getjobs.boss.schedule-from:1970-01-01}") String scheduleFrom) {
        this(dataSource, limit, startHour, LocalDate.parse(scheduleFrom), Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    BossDailyQuota(DataSource dataSource, int limit, int startHour, LocalDate scheduleFrom, Clock clock) {
        if (limit < 0 || startHour < 0 || startHour > 23) throw new IllegalArgumentException("Invalid Boss daily policy");
        this.dataSource = dataSource;
        this.limit = limit;
        this.startHour = startHour;
        this.scheduleFrom = scheduleFrom;
        this.clock = clock;
        if (limit > 0) {
            try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS boss_daily_success (day TEXT PRIMARY KEY, success_count INTEGER NOT NULL CHECK(success_count >= 0))");
            } catch (SQLException e) { throw new IllegalStateException("无法初始化Boss每日成功计数", e); }
        }
    }

    public LocalDate today() { return LocalDate.now(clock); }

    private void initializeDay(Connection connection, LocalDate day) throws SQLException {
        // Seed existing installations once; retries and restarts keep the persisted count.
        try (var statement = connection.prepareStatement("INSERT OR IGNORE INTO boss_daily_success(day,success_count) SELECT ?,COUNT(*) FROM boss_data WHERE delivery_status IN ('已投递','已沟通/附件未确认') AND substr(COALESCE(updated_at,created_at),1,10)=?")) {
            statement.setString(1, day.toString());
            statement.setString(2, day.toString());
            statement.executeUpdate();
        }
    }

    public int successfulToday() {
        // 不设置每日上限时仍显示已确认入库的成功数，不能把实际投递显示成 0。
        if (limit == 0) {
            if (dataSource == null) return 0;
            try (Connection connection = dataSource.getConnection();
                 var statement = connection.prepareStatement("SELECT COUNT(*) FROM boss_data WHERE delivery_status IN ('已投递','已沟通/附件未确认') AND substr(COALESCE(updated_at,created_at),1,10)=?")) {
                statement.setString(1, today().toString());
                try (var rows = statement.executeQuery()) { return rows.next() ? rows.getInt(1) : 0; }
            } catch (SQLException e) { throw new IllegalStateException("无法读取Boss每日成功计数", e); }
        }
        LocalDate day = today();
        try (Connection connection = dataSource.getConnection()) {
            initializeDay(connection, day);
            try (var statement = connection.prepareStatement("SELECT success_count FROM boss_daily_success WHERE day=?")) {
                statement.setString(1, day.toString());
                try (var rows = statement.executeQuery()) { return rows.next() ? rows.getInt(1) : 0; }
            }
        } catch (SQLException e) { throw new IllegalStateException("无法读取Boss每日成功计数，停止投递", e); }
    }

    public void recordSuccess() {
        if (limit == 0) return;
        LocalDate day = today();
        try (Connection connection = dataSource.getConnection()) {
            initializeDay(connection, day);
            try (var statement = connection.prepareStatement("UPDATE boss_daily_success SET success_count=success_count+1 WHERE day=?")) {
                statement.setString(1, day.toString());
                statement.executeUpdate();
            }
        } catch (SQLException e) { throw new IllegalStateException("无法保存Boss每日成功计数，停止投递", e); }
    }

    public String startRestriction() {
        if (limit == 0) return null;
        if (today().isBefore(scheduleFrom)) return "定时投递将从" + scheduleFrom + "上午" + startHour + "点开始";
        if (LocalTime.now(clock).getHour() < startHour) return "尚未到北京时间上午" + startHour + "点";
        if (successfulToday() >= limit) return "今日成功打招呼已达到" + limit + "次，今日任务已停止";
        return null;
    }

    public boolean shouldStop(LocalDate startedOn) {
        return limit > 0 && (!today().equals(startedOn) || startRestriction() != null);
    }

    public Map<String, Object> status() {
        return Map.of("dailySuccessLimit", limit, "dailySuccessfulCount", successfulToday(), "dailyDate", today().toString(),
                "dailyStartHour", startHour, "dailyScheduleFrom", scheduleFrom.toString(), "dailyTimeZone", clock.getZone().getId());
    }
}
