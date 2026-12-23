package com.getjobs.worker.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Retains the explicitly selected site attachment name across rounds and application restarts. */
final class DeliveryResumePreference {
    private final Path file;
    DeliveryResumePreference(Path file) { this.file = file; }

    synchronized String resolve(String requested) {
        try {
            String saved = Files.isRegularFile(file) ? Files.readString(file).strip() : "";
            if (requested == null) return saved.isBlank() ? null : saved;
            String value = requested.strip();
            if (value.length() > 500 || value.contains("\n") || value.contains("\r")) throw new IllegalArgumentException("简历附件名称无效");
            if (!value.equals(saved)) {
                Files.createDirectories(file.toAbsolutePath().getParent());
                Path temporary = Files.createTempFile(file.toAbsolutePath().getParent(), "resume-name-", ".tmp");
                try {
                    Files.writeString(temporary, value);
                    Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
                } finally { Files.deleteIfExists(temporary); }
            }
            return value.isBlank() ? null : value;
        } catch (IOException e) { throw new IllegalStateException("附件选择未能保存，任务尚未提交", e); }
    }
}
