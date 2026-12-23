package com.getjobs.application.service;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 管理 Boss 图片简历。文件保存在程序启动目录之外，不写入 classpath 或 JAR。
 */
@Service
public class BossResumeImageService {

    public static final long MAX_FILE_SIZE = 10L * 1024 * 1024;
    public static final String PREVIEW_URL = "/api/boss/config/resume-image/content";

    private static final List<String> SUPPORTED_EXTENSIONS = List.of("png", "jpg", "gif");
    private final Path storageDirectory;

    public BossResumeImageService() {
        this(Paths.get(System.getProperty("user.dir"), "data", "boss", "resume"));
    }

    BossResumeImageService(Path storageDirectory) {
        this.storageDirectory = storageDirectory.toAbsolutePath().normalize();
    }

    public synchronized ResumeImageInfo save(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择要上传的图片简历");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("图片大小不能超过 10MB");
        }
        return saveImage(file.getBytes());
    }

    public synchronized ResumeImageInfo saveImage(byte[] image) throws IOException {
        return saveImage(image, Map.of());
    }

    public synchronized ResumeImageInfo saveImage(byte[] image, Map<String, Object> source) throws IOException {
        if (image == null || image.length == 0 || image.length > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("请选择 10MB 以内的有效图片");
        }

        Files.createDirectories(storageDirectory);
        Path temporaryFile = Files.createTempFile(storageDirectory, "resume-upload-", ".tmp");
        try {
            Files.write(temporaryFile, image);

            String extension = detectImageExtension(temporaryFile);
            Path target = storageDirectory.resolve("resume." + extension);
            // Receipt is only valid for these exact bytes. Failed image replacement leaves the old receipt unmatched.
            var receipt = new org.json.JSONObject(source);
            receipt.put("sha256", sha256(image));
            Path receiptFile = Files.createTempFile(storageDirectory, "receipt-", ".tmp");
            try {
                Files.writeString(receiptFile, receipt.toString());
                moveReplacing(receiptFile, storageDirectory.resolve("receipt.json"));
            } finally { Files.deleteIfExists(receiptFile); }
            moveReplacing(temporaryFile, target);
            deleteOtherResumeImages(target);
            return toInfo(target);
        } finally {
            Files.deleteIfExists(temporaryFile);
        }
    }

    public synchronized Optional<ResumeImageInfo> getCurrentImage() {
        return findCurrentImagePath().map(path -> {
            try {
                return toInfo(path);
            } catch (IOException e) {
                return null;
            }
        });
    }

    public synchronized Optional<Path> getCurrentImagePath() {
        return findCurrentImagePath();
    }

    public synchronized Map<String, Object> getMetadata() {
        return getCurrentImage()
                .map(info -> {
                    var metadata = new java.util.LinkedHashMap<String, Object>(Map.<String, Object>of(
                        "exists", true,
                        "fileName", info.fileName(),
                        "contentType", info.contentType(),
                        "size", info.size(),
                        "updatedAt", info.updatedAt(),
                        "previewUrl", PREVIEW_URL
                    ));
                    Path receipt = storageDirectory.resolve("receipt.json");
                    try {
                        if (Files.isRegularFile(receipt)) {
                            var saved = new org.json.JSONObject(Files.readString(receipt));
                            if (sha256(Files.readAllBytes(info.path())).equals(saved.optString("sha256")))
                                for (String key : List.of("title", "pages", "source", "documentId", "revision", "template", "fontSize", "lineHeight"))
                                    if (saved.has(key)) metadata.put(key, saved.get(key));
                        }
                    } catch (IOException | org.json.JSONException ignored) { /* Legacy images remain usable without provenance. */ }
                    return (Map<String, Object>) metadata;
                })
                .orElseGet(() -> Map.of("exists", false));
    }

    private static String sha256(byte[] image) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(image)); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private Optional<Path> findCurrentImagePath() {
        for (String extension : SUPPORTED_EXTENSIONS) {
            Path candidate = storageDirectory.resolve("resume." + extension);
            if (Files.isRegularFile(candidate) && Files.isReadable(candidate)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    private String detectImageExtension(Path image) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(image.toFile())) {
            if (input == null) {
                throw new IllegalArgumentException("无法读取图片文件");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException("文件不是有效的 PNG、JPG 或 GIF 图片");
            }

            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                // 读取尺寸会让 ImageIO 实际解析图片头，避免只相信文件名或 Content-Type。
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0) {
                    throw new IllegalArgumentException("图片尺寸无效");
                }
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                return switch (format) {
                    case "png" -> "png";
                    case "jpeg", "jpg" -> "jpg";
                    case "gif" -> "gif";
                    default -> throw new IllegalArgumentException("仅支持 PNG、JPG、JPEG 和 GIF 图片");
                };
            } finally {
                reader.dispose();
            }
        }
    }

    private void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void deleteOtherResumeImages(Path retained) throws IOException {
        for (String extension : SUPPORTED_EXTENSIONS) {
            Path candidate = storageDirectory.resolve("resume." + extension);
            if (!candidate.equals(retained)) {
                Files.deleteIfExists(candidate);
            }
        }
    }

    private ResumeImageInfo toInfo(Path path) throws IOException {
        String fileName = path.getFileName().toString();
        String extension = fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String contentType = switch (extension) {
            case "png" -> "image/png";
            case "gif" -> "image/gif";
            default -> "image/jpeg";
        };
        return new ResumeImageInfo(
                path,
                fileName,
                contentType,
                Files.size(path),
                Files.getLastModifiedTime(path).toMillis()
        );
    }

    public record ResumeImageInfo(Path path, String fileName, String contentType, long size, long updatedAt) {
    }
}
