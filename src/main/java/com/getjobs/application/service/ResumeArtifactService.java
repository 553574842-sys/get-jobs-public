package com.getjobs.application.service;

import jakarta.annotation.PostConstruct;
import org.apache.pdfbox.Loader;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.security.MessageDigest;

/** A confirmed PDF is an immutable file, separate from mutable source documents and layouts. */
@Service
public class ResumeArtifactService {
    public record Artifact(String id, String title, String source, String documentId, int documentRevision,
                           String layout, int pages, int size, String sha256, String createdAt) {}
    private final JdbcTemplate db;
    private final ResumeService resumes;
    private final ResumePdfService pdf;

    public ResumeArtifactService(DataSource source, ResumeService resumes, ResumePdfService pdf) {
        this.db = new JdbcTemplate(source); this.resumes = resumes; this.pdf = pdf;
    }
    @PostConstruct public void initialize() {
        db.execute("""
                CREATE TABLE IF NOT EXISTS resume_artifacts (
                  id TEXT PRIMARY KEY, title TEXT NOT NULL, source TEXT NOT NULL, document_id TEXT,
                  document_revision INTEGER NOT NULL, layout TEXT NOT NULL, pages INTEGER NOT NULL,
                  size INTEGER NOT NULL, sha256 TEXT NOT NULL, created_at TEXT NOT NULL, pdf BLOB NOT NULL)
                """);
    }
    public List<Artifact> list() { return db.query("SELECT id,title,source,document_id,document_revision,layout,pages,size,sha256,created_at FROM resume_artifacts ORDER BY created_at DESC", this::read); }
    public Artifact get(String id) {
        return db.query("SELECT id,title,source,document_id,document_revision,layout,pages,size,sha256,created_at FROM resume_artifacts WHERE id=?", this::read, id)
                .stream().findFirst().orElseThrow(() -> error(HttpStatus.NOT_FOUND, "成品文件不存在，请重新选择"));
    }
    public byte[] bytes(String id) {
        get(id);
        return db.queryForObject("SELECT pdf FROM resume_artifacts WHERE id=?", byte[].class, id);
    }
    public Artifact fromDocument(String id, int revision, ResumePdfService.Layout layout) {
        var source = resumes.document(id);
        if (source.revision() != revision) throw error(HttpStatus.CONFLICT, "资料已更新，请核对新内容后再确认成品");
        var chosen = layout == null ? resumes.layout(id) : layout;
        byte[] rendered = pdf.render(source.title(), source.content(), chosen);
        if (resumes.document(id).revision() != revision) throw error(HttpStatus.CONFLICT, "生成期间资料已更新，请重新预览");
        return save(source.title(), rendered, "DOCUMENT", id, revision,
                chosen.template() + ":" + chosen.fontSize() + ":" + chosen.lineHeight());
    }
    public Artifact upload(String title, byte[] bytes, String source) {
        if (!List.of("PDF", "EDITED").contains(source)) throw error(HttpStatus.BAD_REQUEST, "不支持的成品来源");
        return save(title, bytes, source, null, 0, "");
    }
    private Artifact save(String title, byte[] bytes, String source, String documentId, int revision, String layout) {
        if (bytes == null || bytes.length == 0 || bytes.length > 5 * 1024 * 1024)
            throw error(HttpStatus.BAD_REQUEST, "请选择 5 MB 以内的 PDF 成品，当前输入和原稿仍保留");
        int pages;
        try (var document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()) throw error(HttpStatus.BAD_REQUEST, "请先解除 PDF 密码后再保存成品");
            pages = document.getNumberOfPages();
            if (pages < 1 || pages > 100) throw error(HttpStatus.BAD_REQUEST, "成品 PDF 需包含 1 至 100 页");
            for (var page : document.getPages()) {
                var box = page.getCropBox();
                double width = box.getWidth(), height = box.getHeight();
                if (!Double.isFinite(width) || !Double.isFinite(height) || width <= 0 || height <= 0 || width * height * 4 > 18_000_000)
                    throw error(HttpStatus.BAD_REQUEST, "PDF 页面尺寸过大，请先调整页面尺寸；原稿仍保留");
            }
        } catch (ResponseStatusException e) { throw e; }
        catch (Exception e) { throw error(HttpStatus.BAD_REQUEST, "无法读取 PDF，请使用有效的未加密文件"); }
        String name = Objects.requireNonNullElse(title, "简历成品").replaceAll("[\\r\\n\\p{Cntrl}\\\\/:*?\"<>|]", "_").trim();
        if (name.isBlank()) name = "简历成品";
        if (name.length() > 120) name = name.substring(0, 120);
        String digest;
        try { digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception e) { throw new IllegalStateException(e); }
        var artifact = new Artifact(UUID.randomUUID().toString(), name, source, documentId, revision, layout, pages, bytes.length, digest, Instant.now().toString());
        db.update("INSERT INTO resume_artifacts VALUES(?,?,?,?,?,?,?,?,?,?,?)", artifact.id(), name, source, documentId, revision, layout, pages, bytes.length, digest, artifact.createdAt(), bytes);
        return artifact;
    }
    private Artifact read(ResultSet rs, int row) throws SQLException {
        return new Artifact(rs.getString("id"), rs.getString("title"), rs.getString("source"), rs.getString("document_id"), rs.getInt("document_revision"), rs.getString("layout"), rs.getInt("pages"), rs.getInt("size"), rs.getString("sha256"), rs.getString("created_at"));
    }
    private static ResponseStatusException error(HttpStatus status, String text) { return new ResponseStatusException(status, text); }
}
