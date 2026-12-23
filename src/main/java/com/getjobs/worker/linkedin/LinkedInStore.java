package com.getjobs.worker.linkedin;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.Loader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.nio.file.*;
import java.sql.*;
import java.text.Normalizer;
import java.time.*;
import java.util.*;

/** LinkedIn owns its settings, profile and history; it never reads Boss configuration. */
@Service
public class LinkedInStore {
    public record Settings(String keywords, String location, int dailyLimit, boolean autoSubmit,
                           Map<String, String> answers) {}
    public record Application(String jobId, String title, String url, String state, String message, String updatedAt) {}
    public record Resume(String name, boolean ready) {}
    private final DataSource source;
    private final ObjectMapper json;
    private final Path directory;
    private final Clock clock;

    @Autowired
    public LinkedInStore(DataSource source, ObjectMapper json,
                         @Value("${getjobs.linkedin.directory:data/linkedin}") String directory) {
        this(source, json, Path.of(directory), Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    LinkedInStore(DataSource source, ObjectMapper json, Path directory, Clock clock) {
        this.source = source;
        this.json = json;
        this.directory = directory.toAbsolutePath().normalize();
        this.clock = clock;
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS linkedin_config (id INTEGER PRIMARY KEY CHECK(id=1), settings TEXT NOT NULL)");
            statement.execute("CREATE TABLE IF NOT EXISTS linkedin_applications (job_id TEXT PRIMARY KEY, title TEXT NOT NULL, url TEXT NOT NULL, state TEXT NOT NULL, message TEXT NOT NULL, success_day TEXT, updated_at TEXT NOT NULL)");
        } catch (SQLException e) { throw new IllegalStateException("无法初始化领英数据表", e); }
    }

    public synchronized Settings settings() {
        try (var connection = source.getConnection(); var query = connection.createStatement();
             var rows = query.executeQuery("SELECT settings FROM linkedin_config WHERE id=1")) {
            return rows.next() ? json.readValue(rows.getString(1), Settings.class)
                    : new Settings("", "", 20, false, Map.of());
        } catch (Exception e) { throw new IllegalStateException("无法读取领英配置", e); }
    }

    public synchronized Settings save(Settings input) {
        if (input == null || input.dailyLimit() < 1 || input.dailyLimit() > 150)
            throw invalid("每日成功上限请填写 1–150");
        String keywords = bounded(input.keywords(), 200), location = bounded(input.location(), 200);
        Map<String, String> answers = new LinkedHashMap<>();
        if (input.answers() != null) input.answers().forEach((question, answer) -> {
            String key = normalize(bounded(question, 500));
            String value = bounded(answer, 4000);
            if (!key.isBlank() && !value.isBlank()) {
                if (answers.containsKey(key)) throw invalid("存在重复的问题，请合并后保存");
                answers.put(key, value);
            }
        });
        if (answers.size() > 200) throw invalid("最多保存 200 条答案");
        Settings result = new Settings(keywords, location, input.dailyLimit(), input.autoSubmit(), answers);
        try (var connection = source.getConnection(); var query = connection.prepareStatement(
                "INSERT INTO linkedin_config(id,settings) VALUES(1,?) ON CONFLICT(id) DO UPDATE SET settings=excluded.settings")) {
            query.setString(1, json.writeValueAsString(result));
            query.executeUpdate();
            return result;
        } catch (Exception e) { throw new IllegalStateException("无法保存领英配置", e); }
    }

    public Path profile() { return directory.resolve("browser-profile"); }
    public Path resumePath() { return directory.resolve("resume.pdf"); }
    public Resume resume() { return new Resume("resume.pdf", Files.isRegularFile(resumePath())); }
    public synchronized Resume upload(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > 2 * 1024 * 1024)
            throw invalid("请选择 2 MB 以内的 PDF 简历");
        Path temporary = null;
        try {
            byte[] content = file.getBytes();
            try (var document = Loader.loadPDF(content)) {
                if (document.isEncrypted() || document.getNumberOfPages() < 1 || document.getNumberOfPages() > 20)
                    throw invalid("请上传未加密、1–20 页的 PDF 简历");
            }
            Files.createDirectories(directory);
            temporary = Files.createTempFile(directory, "resume-", ".tmp");
            Files.write(temporary, content);
            try { Files.move(temporary, resumePath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temporary, resumePath(), StandardCopyOption.REPLACE_EXISTING); }
            return resume();
        } catch (ResponseStatusException e) { throw e; }
        catch (Exception e) { throw invalid("无法读取该 PDF，请检查文件内容和加密设置"); }
        finally { if (temporary != null) try { Files.deleteIfExists(temporary); } catch (Exception ignored) {} }
    }

    public String day() { return LocalDate.now(clock).toString(); }
    public synchronized int successfulToday() {
        return count("SELECT COUNT(*) FROM linkedin_applications WHERE state='submitted' AND success_day=?", day());
    }
    public synchronized boolean unresolved() {
        return count("SELECT COUNT(*) FROM linkedin_applications WHERE state IN ('submitting','submit_unconfirmed')", null) > 0;
    }
    public synchronized boolean shouldSkip(String jobId) {
        return count("SELECT COUNT(*) FROM linkedin_applications WHERE job_id=? AND state IN ('submitted','already_applied','submitting','submit_unconfirmed')", jobId) > 0;
    }

    /** Persist the intent BEFORE clicking. A crash or ambiguous result can never cause a blind retry. */
    public synchronized void beginSubmission(String jobId, String title, String url, int limit) {
        if (unresolved()) throw invalid("存在结果待核实的投递，请先在领英核实并处理记录");
        if (shouldSkip(jobId)) throw invalid("此岗位已申请或提交结果待核实");
        if (successfulToday() >= limit) throw invalid("今日领英成功投递已达到上限");
        record(jobId, title, url, "submitting", "正在等待领英确认提交结果");
    }

    public synchronized void record(String jobId, String title, String url, String state, String message) {
        try (var connection = source.getConnection(); var query = connection.prepareStatement("""
                INSERT INTO linkedin_applications(job_id,title,url,state,message,success_day,updated_at) VALUES(?,?,?,?,?,?,?)
                ON CONFLICT(job_id) DO UPDATE SET title=excluded.title,url=excluded.url,state=excluded.state,
                  message=excluded.message,success_day=excluded.success_day,updated_at=excluded.updated_at
                """)) {
            query.setString(1, jobId); query.setString(2, title); query.setString(3, url);
            query.setString(4, state); query.setString(5, message);
            // Preserve the attempt's day across midnight and later manual reconciliation.
            query.setString(6, Set.of("submitted", "submitting", "submit_unconfirmed").contains(state) ? submissionDay(jobId) : null);
            query.setString(7, OffsetDateTime.now(clock).toString());
            query.executeUpdate();
        } catch (SQLException e) { throw new IllegalStateException("无法保存领英投递记录", e); }
    }

    public synchronized List<Application> history() {
        List<Application> result = new ArrayList<>();
        try (var connection = source.getConnection(); var query = connection.createStatement();
             var rows = query.executeQuery("SELECT job_id,title,url,state,message,updated_at FROM linkedin_applications ORDER BY updated_at DESC LIMIT 100")) {
            while (rows.next()) result.add(new Application(rows.getString(1), rows.getString(2), rows.getString(3),
                    rows.getString(4), rows.getString(5), rows.getString(6)));
            return result;
        } catch (SQLException e) { throw new IllegalStateException("无法读取领英投递记录", e); }
    }

    public synchronized void reconcile(String jobId, boolean submitted) {
        Application item = history().stream().filter(row -> row.jobId().equals(jobId)).findFirst()
                .orElseThrow(() -> invalid("未找到该投递记录"));
        if (!Set.of("submitting", "submit_unconfirmed").contains(item.state())) throw invalid("该记录无需核实");
        // An operator-confirmed success belongs to the submission day, even when checked on a later day.
        try (var connection = source.getConnection(); var query = connection.prepareStatement(
                "UPDATE linkedin_applications SET state=?,message=?,success_day=? WHERE job_id=? AND state IN ('submitting','submit_unconfirmed')")) {
            query.setString(1, submitted ? "submitted" : "not_submitted");
            query.setString(2, submitted ? "用户已在领英核实成功" : "用户已在领英核实未提交");
            query.setString(3, submitted ? submissionDay(jobId) : null);
            query.setString(4, jobId); query.executeUpdate();
        } catch (SQLException e) { throw new IllegalStateException("无法核实领英投递记录", e); }
    }

    private int count(String sql, String parameter) {
        try (var connection = source.getConnection(); var query = connection.prepareStatement(sql)) {
            if (parameter != null) query.setString(1, parameter);
            try (var rows = query.executeQuery()) { return rows.next() ? rows.getInt(1) : 0; }
        } catch (SQLException e) { throw new IllegalStateException("无法查询领英投递记录", e); }
    }
    private String submissionDay(String jobId) {
        try (var connection = source.getConnection(); var query = connection.prepareStatement("SELECT success_day FROM linkedin_applications WHERE job_id=?")) {
            query.setString(1, jobId);
            try (var rows = query.executeQuery()) { return rows.next() && rows.getString(1) != null ? rows.getString(1) : day(); }
        } catch (SQLException e) { throw new IllegalStateException("无法读取领英投递日期", e); }
    }
    static String normalize(String value) {
        return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFKC)
                .replaceAll("[＊*]", "").replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }
    private static String bounded(String value, int maximum) {
        String result = value == null ? "" : value.trim();
        if (result.length() > maximum) throw invalid("输入内容过长");
        return result;
    }
    static ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
}
