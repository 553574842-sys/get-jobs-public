package com.getjobs.application.service;

import com.getjobs.worker.service.BossJobService;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

/** Prepare an immutable, local attachment; only explicit activation replaces the Boss image. */
@Service
public class ResumeDeliveryService {
    private static final int MAX_PDF_BYTES = 5 * 1024 * 1024;
    private static final long MAX_PIXELS = 18_000_000;
    private static final float SCALE = 2; // 144 DPI, retaining every PDF page in reading order.
    private final ResumeService resumes;
    private final ResumePdfService pdf;
    private final BossResumeImageService images;
    private final BossJobService boss;
    // ponytail: one pending local preview for 30 minutes; use per-user storage if shared hosting is introduced.
    private Prepared pending;

    public record Preview(String token, String title, int pages, int width, int height, String image) {}
    private record Prepared(Preview preview, byte[] png, String previousImageHash,
                            String documentId, int revision, ResumePdfService.Layout layout, Instant expiresAt) {}

    public ResumeDeliveryService(ResumeService resumes, ResumePdfService pdf,
                                 BossResumeImageService images, BossJobService boss) {
        this.resumes = resumes;
        this.pdf = pdf;
        this.images = images;
        this.boss = boss;
    }

    public synchronized Preview previewDocument(String id, int revision) {
        return previewDocument(id, revision, null);
    }

    public synchronized Preview previewDocument(String id, int revision, ResumePdfService.Layout layout) {
        var document = resumes.document(id);
        if (document.revision() != revision) throw conflict("简历已更新，请重新载入后生成投递预览");
        byte[] rendered = layout == null ? pdf.render(document.title(), document.content()) : pdf.render(document.title(), document.content(), layout);
        return prepare(document.title(), rendered, id, revision, layout == null ? ResumePdfService.DEFAULT_LAYOUT : layout);
    }

    public synchronized Preview previewFile(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty() || file.getSize() > MAX_PDF_BYTES)
            throw invalid("请选择 5 MB 以内的 PDF 简历");
        String title = file.getOriginalFilename() == null ? "精排简历.pdf" : file.getOriginalFilename();
        title = title.replaceAll("[\\r\\n\\p{Cntrl}]", " ");
        if (title.length() > 120) title = title.substring(0, 120);
        return prepare(title, file.getBytes(), null, 0, null);
    }

    public synchronized Preview previewPdfBytes(String title, byte[] bytes) {
        return prepare(title, bytes, null, 0, null);
    }

    private Preview prepare(String title, byte[] bytes, String documentId, int revision, ResumePdfService.Layout layout) {
        if (bytes.length > MAX_PDF_BYTES) throw invalid("PDF 超过 5 MB，请压缩后再生成投递图片");
        try (var document = Loader.loadPDF(bytes)) {
            int count = document.getNumberOfPages();
            if (document.isEncrypted() || count < 1 || count > 4)
                throw invalid("请使用未加密、1 至 4 页的 PDF 简历");
            int width = 0, height = 0;
            for (var page : document.getPages()) {
                var box = page.getCropBox();
                if (!Float.isFinite(box.getWidth()) || !Float.isFinite(box.getHeight())
                        || box.getWidth() <= 0 || box.getHeight() <= 0
                        || box.getWidth() > 2000 || box.getHeight() > 2000)
                    throw invalid("PDF 页面尺寸无效或过大，请按常规纸张大小导出");
                int w = Math.max(1, (int) Math.floor(box.getWidth() * SCALE));
                int h = Math.max(1, (int) Math.floor(box.getHeight() * SCALE));
                if (Math.floorMod(page.getRotation(), 180) != 0) { int swap = w; w = h; h = swap; }
                width = Math.max(width, w);
                height += h;
            }
            if ((long) width * height > MAX_PIXELS) throw invalid("PDF 页面像素过大，请减少页数或调整页面尺寸");
            var combined = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            var graphics = combined.createGraphics();
            try {
                graphics.setColor(Color.WHITE);
                graphics.fillRect(0, 0, width, height);
                var renderer = new PDFRenderer(document);
                renderer.setSubsamplingAllowed(true);
                int y = 0;
                for (int page = 0; page < count; page++) {
                    var rendered = renderer.renderImage(page, SCALE, ImageType.RGB);
                    graphics.drawImage(rendered, (width - rendered.getWidth()) / 2, y, null);
                    y += rendered.getHeight();
                    rendered.flush();
                }
            } finally { graphics.dispose(); }
            var buffer = new ByteArrayOutputStream();
            ImageIO.write(combined, "png", buffer);
            combined.flush();
            byte[] png = buffer.toByteArray();
            if (png.length > BossResumeImageService.MAX_FILE_SIZE) throw invalid("生成图片超过 10 MB，请压缩原 PDF 后重试");
            var preview = new Preview(UUID.randomUUID().toString(), title, count, width, height,
                    "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(png));
            pending = new Prepared(preview, png, currentImageHash(), documentId, revision, layout, Instant.now().plusSeconds(1800));
            return preview;
        } catch (IOException e) {
            throw invalid("无法读取 PDF，请使用未加密且可正常打开的 PDF 简历");
        }
    }

    public synchronized Map<String, Object> activate(String token) throws IOException {
        if (pending == null || token == null || !pending.preview().token().equals(token)
                || !pending.expiresAt().isAfter(Instant.now()))
            throw conflict("投递预览已失效，请重新生成并核对");
        if (boss.isRunning()) throw conflict("Boss 任务正在运行，请停止任务后再更换图片简历");
        if (pending.documentId() != null && resumes.document(pending.documentId()).revision() != pending.revision())
            throw conflict("简历已更新，请重新生成投递预览");
        synchronized (images) {
            if (!currentImageHash().equals(pending.previousImageHash()))
                throw conflict("Boss 图片简历已在其他页面更新，请重新预览后再替换");
            var source = new java.util.LinkedHashMap<String, Object>();
            source.put("title", pending.preview().title());
            source.put("pages", pending.preview().pages());
            source.put("source", pending.documentId() == null ? "PDF" : "DOCUMENT");
            if (pending.documentId() != null) {
                source.put("documentId", pending.documentId()); source.put("revision", pending.revision());
                source.put("template", pending.layout().template());
                source.put("fontSize", pending.layout().fontSize()); source.put("lineHeight", pending.layout().lineHeight());
            }
            images.saveImage(pending.png(), source);
            pending = null;
            return images.getMetadata();
        }
    }

    public Map<String, Object> current() { return images.getMetadata(); }

    private String currentImageHash() throws IOException {
        var path = images.getCurrentImagePath();
        if (path.isEmpty()) return "";
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path.get()))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
}
