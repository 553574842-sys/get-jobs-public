package com.getjobs.application.service;

import com.getjobs.application.controller.ResumeController;
import com.getjobs.worker.service.BossJobService;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.sqlite.SQLiteDataSource;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Build the UI with NEXT_PUBLIC_API_BASE='' and copy-dist.mjs before enabling this browser check. */
@EnabledIfEnvironmentVariable(named = "GETJOBS_TEST_RESUME_UI", matches = "1")
class ResumeBrowserTest {
    @TempDir Path directory;

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import({ResumeController.class, ResumeService.class, ResumeFileService.class, ResumePdfService.class, ResumeDeliveryService.class, SavedJobs.class})
    static class App {
        @Bean DataSource dataSource(@Value("${resume.test.database}") String database) {
            SQLiteDataSource source = new SQLiteDataSource();
            source.setUrl("jdbc:sqlite:" + database);
            return source;
        }
        @Bean AiService aiService() {
            AiService ai = mock(AiService.class);
            when(ai.isConfigured()).thenReturn(true);
            when(ai.sendRequest(anyString())).thenAnswer(call -> {
                String prompt = call.getArgument(0);
                if (prompt.contains("目标岗位：Agent 产品经理")) return projectResponse("设计工具调用", 7, "工具调用");
                if (prompt.contains("目标岗位：AI 质量产品经理")) return projectResponse("评估引用可靠性", 10, "引用校验");
                return """
                    {"summary":"可以明确报表处理职责。","strengths":["具备报表处理经历"],"gaps":["岗位要求的 SQL 能力尚缺少经历佐证"],
                    "questions":["报表处理频率是多少？"],"keywords":["报表","SQL"],"suggestions":[
                    {"line":4,"before":"  负责处理 10 份报表。","after":"  独立主导使用 SQL 处理报表 10 份。","reason":"直接说明完成的工作。","evidenceLines":[4]}]}
                    """;
            });
            return ai;
        }
        private static String projectResponse(String requirement, int line, String label) {
            return """
                    {"summary":"核对项目与岗位要求。","strengths":[],"gaps":[],"questions":[],"keywords":[],"suggestions":[],
                    "requirements":[{"text":"%s","evidenceLines":[%d]}],
                    "projectLabels":[{"line":%d,"label":"%s"}]}
                    """.formatted(requirement, line, line, label);
        }
        @Bean BossJobService bossJobService() { return mock(BossJobService.class); }
        @Bean BossResumeImageService bossResumeImageService(@Value("${resume.test.database}") String database) {
            return new BossResumeImageService(Path.of(database).getParent().resolve("attachment"));
        }
    }

    @RestController
    static class SavedJobs {
        @GetMapping("/api/boss/list") Map<String, Object> jobs() {
            return Map.of("total", 1, "items", List.of(Map.of("id", 1, "companyName", "示例公司", "jobName", "数据分析师",
                    "jobDescription", "负责报表分析，使用 SQL 查询数据。", "location", "测试城市")));
        }
    }

    @Test void completeBrowserWorkflow() throws Exception {
        try (var context = new SpringApplicationBuilder(App.class).web(WebApplicationType.SERVLET).run(
                "--server.port=0", "--server.address=127.0.0.1", "--spring.main.banner-mode=off",
                "--logging.level.root=WARN", "--logging.file.name=build/resume-smoke-server.log",
                "--resume.test.database=" + directory.resolve("smoke.db"))) {
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            Process process = new ProcessBuilder("node", "src/test/scripts/resume-smoke.cjs", Integer.toString(port))
                    .redirectErrorStream(true).redirectOutput(Path.of("build", "resume-smoke.log").toFile()).start();
            if (!process.waitFor(150, TimeUnit.SECONDS)) {
                process.descendants().forEach(ProcessHandle::destroy);
                process.destroyForcibly();
                fail("Browser check timed out; see build/resume-smoke.log");
            }
            assertEquals(0, process.exitValue(), "See build/resume-smoke.log");
            assertTrue(java.nio.file.Files.isRegularFile(directory.resolve("attachment/resume.png")));
            try (var agent = Loader.loadPDF(Path.of("build/resume-agent-test.pdf").toFile());
                 var quality = Loader.loadPDF(Path.of("build/resume-quality-test.pdf").toFile())) {
                String agentText = new PDFTextStripper().getText(agent).replaceAll("\\s+", "");
                String qualityText = new PDFTextStripper().getText(quality).replaceAll("\\s+", "");
                assertTrue(agentText.indexOf("旅行助手") < agentText.indexOf("知识库"));
                assertTrue(qualityText.indexOf("知识库") < qualityText.indexOf("旅行助手"));
                assertTrue(agentText.contains("工具调用调用地图工具取得地点和路线"));
                assertTrue(qualityText.contains("引用校验校验引用是否来自原始片段"));
                assertFalse(qualityText.contains("保留来源定位"));
                assertTrue(qualityText.indexOf("教育经历") < qualityText.indexOf("项目经历"));
            }
        }
    }
}
