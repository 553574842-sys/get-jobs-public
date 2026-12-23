package com.getjobs.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.getjobs.application.service.OnlineExperienceService.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.time.Instant;
import java.util.*;

/** Durable task ownership and write-ahead checkpoints; uses the existing application database. */
final class OnlineExperienceTaskStore {
    record Task(String id, String token, String platform, String status, String message, Snapshot snapshot,
                String createdAt, String updatedAt) {}
    record Item(String id, String taskId, int ordinal, Change change, String status, String message,
                int retries, List<String> fields, String formState, String verificationState) {}
    static final Set<String> TERMINAL = Set.of("completed", "completed_with_issues", "cancelled");
    final JdbcTemplate db;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    OnlineExperienceTaskStore(DataSource source, ObjectMapper json) {
        db = new JdbcTemplate(source); this.json = json;
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    }
    void initialize() {
        db.execute("""
                CREATE TABLE IF NOT EXISTS online_experience_tasks (
                  id TEXT PRIMARY KEY, preview_token TEXT NOT NULL UNIQUE, platform TEXT NOT NULL,
                  status TEXT NOT NULL, message TEXT NOT NULL, snapshot TEXT NOT NULL,
                  created_at TEXT NOT NULL, updated_at TEXT NOT NULL)
                """);
        db.execute("""
                CREATE UNIQUE INDEX IF NOT EXISTS online_experience_one_task_per_platform
                ON online_experience_tasks(platform) WHERE status NOT IN ('completed','completed_with_issues','cancelled')
                """);
        db.execute("""
                CREATE TABLE IF NOT EXISTS online_experience_items (
                  id TEXT PRIMARY KEY, task_id TEXT NOT NULL, ordinal INTEGER NOT NULL,
                  change_json TEXT NOT NULL, status TEXT NOT NULL, message TEXT NOT NULL,
                  retries INTEGER NOT NULL DEFAULT 0, fields_json TEXT NOT NULL DEFAULT '[]', form_state TEXT, verification_state TEXT,
                  UNIQUE(task_id, ordinal))
                """);
        if (db.queryForList("PRAGMA table_info(online_experience_items)").stream().noneMatch(column -> "verification_state".equals(column.get("name"))))
            db.execute("ALTER TABLE online_experience_items ADD COLUMN verification_state TEXT");
    }
    synchronized Task create(String id, String token, BatchSelection selection) {
        return tx.execute(ignored -> {
            String now = Instant.now().toString();
            db.update("INSERT INTO online_experience_tasks VALUES(?,?,?,?,?,?,?,?)", id, token, selection.platform(),
                    "queued", "整批已加入填写队列", encode(selection.snapshot()), now, now);
            for (Change change : selection.changes()) {
                String state = change.action() == Action.UNCHANGED ? "unchanged" : change.action() == Action.BLOCKED ? "blocked" : "pending";
                db.update("INSERT INTO online_experience_items(id,task_id,ordinal,change_json,status,message) VALUES(?,?,?,?,?,?)",
                        UUID.randomUUID().toString(), id, change.index(), encode(change), state,
                        change.message() == null ? "" : change.message());
            }
            return get(id);
        });
    }
    Task get(String id) {
        return db.query("SELECT * FROM online_experience_tasks WHERE id=?", (r,n) -> new Task(r.getString("id"),
                r.getString("preview_token"), r.getString("platform"), r.getString("status"), r.getString("message"),
                decode(r.getString("snapshot"), Snapshot.class), r.getString("created_at"), r.getString("updated_at")), id)
                .stream().findFirst().orElse(null);
    }
    Task token(String token) {
        return db.queryForList("SELECT id FROM online_experience_tasks WHERE preview_token=?", String.class, token)
                .stream().findFirst().map(this::get).orElse(null);
    }
    List<Task> list() {
        return db.queryForList("SELECT id FROM online_experience_tasks ORDER BY updated_at DESC LIMIT 50", String.class)
                .stream().map(this::get).toList();
    }
    List<Item> items(String id) {
        return db.query("SELECT * FROM online_experience_items WHERE task_id=? ORDER BY ordinal", (r,n) -> new Item(
                r.getString("id"), r.getString("task_id"), r.getInt("ordinal"), decode(r.getString("change_json"), Change.class),
                r.getString("status"), r.getString("message"), r.getInt("retries"),
                List.of(decode(r.getString("fields_json"), String[].class)), r.getString("form_state"), r.getString("verification_state")), id);
    }
    List<Task> active() {
        return db.queryForList("SELECT id FROM online_experience_tasks WHERE status NOT IN ('completed','completed_with_issues','cancelled') ORDER BY created_at", String.class)
                .stream().map(this::get).toList();
    }
    boolean active(String platform) { return active().stream().anyMatch(t -> t.platform().equals(platform)); }
    void state(String id, String status, String message) {
        db.update("UPDATE online_experience_tasks SET status=?,message=?,updated_at=? WHERE id=?",
                status, message, Instant.now().toString(), id);
    }
    void progress(String id, String status, String message) {
        db.update("UPDATE online_experience_tasks SET status=?,message=?,updated_at=? WHERE id=? AND status IN ('queued','running','checking_result')",
                status, message, Instant.now().toString(), id);
    }
    void item(Item item, String status, String message, int retries, List<String> fields, String formState) {
        db.update("UPDATE online_experience_items SET status=?,message=?,retries=?,fields_json=?,form_state=? WHERE id=?",
                status, message, retries, encode(fields), formState, item.id());
    }
    void verification(Item item, String state) {
        db.update("UPDATE online_experience_items SET verification_state=? WHERE id=?", state, item.id());
    }
    synchronized void stage(Item item, Change change, Snapshot before) {
        tx.executeWithoutResult(ignored -> {
            db.update("UPDATE online_experience_tasks SET snapshot=?,updated_at=? WHERE id=?", encode(before), Instant.now().toString(), item.taskId());
            db.update("UPDATE online_experience_items SET change_json=?,status='editing',form_state=NULL,verification_state=NULL WHERE id=?", encode(change), item.id());
        });
    }
    synchronized void verified(Item item, Snapshot after) {
        tx.executeWithoutResult(ignored -> {
            item(item, "verified", "网站保存成功，回读一致", 0, List.of(), null);
            db.update("UPDATE online_experience_tasks SET snapshot=?,updated_at=? WHERE id=?", encode(after), Instant.now().toString(), item.taskId());
        });
    }
    private String encode(Object value) { try { return json.writeValueAsString(value); } catch (Exception e) { throw new IllegalStateException("无法保存填写进度", e); } }
    private <T> T decode(String value, Class<T> type) { try { return json.readValue(value, type); } catch (Exception e) { throw new IllegalStateException("无法读取填写进度", e); } }
}
