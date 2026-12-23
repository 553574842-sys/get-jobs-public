package com.getjobs.application.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

final class ResumeCodexModel {
    static final String MODEL = "gpt-6.1-sol";
    private static final Semaphore RUNNING = new Semaphore(1);

    private ResumeCodexModel() {}

    static String generate(String executable, String prompt) {
        return generate(executable, prompt, List.of());
    }

    static String generate(String executable, String prompt, List<byte[]> images) {
        return run(executable, prompt, images, false, 90);
    }

    static String research(String executable, String prompt) {
        return research(executable, prompt, List.of());
    }

    static String research(String executable, String prompt, List<byte[]> images) {
        return research(executable, prompt, images, 600);
    }

    static String research(String executable, String prompt, List<byte[]> images, int timeoutSeconds) {
        return run(executable, prompt, images, true, timeoutSeconds);
    }

    static String review(String executable, String prompt, boolean openSources) {
        return run(executable, prompt, List.of(), openSources, 175);
    }

    private static String run(String executable, String prompt, List<byte[]> images, boolean search, int timeoutSeconds) {
        if (!RUNNING.tryAcquire())
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有 GPT 分析正在运行，请稍后重试");
        Path folder = null;
        Path response = null;
        List<Path> attachments = new ArrayList<>();
        Process process = null;
        try {
            folder = Files.createTempDirectory("getjobs-gpt-");
            response = folder.resolve("response.json");
            var args = new ArrayList<>(List.of(executable, "exec", "--model", MODEL,
                    "--ignore-user-config", "--ephemeral", "--skip-git-repo-check", "--sandbox", "read-only",
                    "-c", "model_provider=\"getjobs_openai\"", "-c", "model_providers.getjobs_openai.name=\"OpenAI\"",
                    "-c", "model_providers.getjobs_openai.wire_api=\"responses\"",
                    "-c", "model_providers.getjobs_openai.requires_openai_auth=true",
                    "-c", "model_providers.getjobs_openai.supports_websockets=false",
                    "-c", "approval_policy=\"never\"", "-c", search ? "web_search=\"live\"" : "web_search=\"disabled\"",
                    "-c", "model_reasoning_effort=\"low\"", "--disable", "apps", "--disable", "shell_tool",
                    "--disable", "multi_agent", "--disable", "multi_agent_v2",
                    "--enable", "skip_host_skill_discovery", "--disable", "skill_search",
                    "--cd", folder.toString(), "--color", "never", "--output-last-message", response.toString()));
            for (int index = 0; index < images.size(); index++) {
                byte[] image = images.get(index);
                String suffix = image.length > 0 && image[0] == (byte) 0x89 ? ".png"
                        : image.length > 0 && image[0] == 'R' ? ".webp" : ".jpg";
                Path attachment = folder.resolve("page-" + (index + 1) + suffix);
                attachments.add(attachment);
                Files.write(attachment, image);
                args.addAll(List.of("--image", attachment.toString()));
            }
            args.add("-");
            var command = new ProcessBuilder(args).directory(folder.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD);
            process = command.start();
            try (var stdin = process.getOutputStream()) {
                stdin.write(prompt.getBytes(StandardCharsets.UTF_8));
            }
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS))
                throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, search ? "联网调研超时，请重试" : "GPT 生成超时，请重试");
            if (process.exitValue() != 0 || !Files.isRegularFile(response) || Files.size(response) > (search ? 160_000 : 50_000))
                throw new IOException("Codex returned no usable response");
            return Files.readString(response, StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GPT 调用失败，请检查本机 Codex 的安装和登录状态");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "GPT 生成已中断，请重试");
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
            try {
                for (Path attachment : attachments) Files.deleteIfExists(attachment);
                if (response != null) Files.deleteIfExists(response);
                if (folder != null) Files.deleteIfExists(folder);
            } catch (IOException ignored) {
                // A process being terminated can briefly keep the temporary response open.
            } finally {
                RUNNING.release();
            }
        }
    }
}
