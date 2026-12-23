package com.getjobs.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Explicitly opted-in external call, using synthetic material and a temporary database. */
@EnabledIfEnvironmentVariable(named = "GETJOBS_TEST_MINIMAX", matches = "1")
class MiniMaxResumeIntegrationTest {
    @TempDir Path directory;

    @Test void diagnosesSyntheticResumeThroughDomesticM3WithoutChangingMaster() throws Exception {
        String key = System.getenv("MINIMAX_API_KEY");
        assertNotNull(key, "Set MINIMAX_API_KEY locally; never put it in a test fixture");
        assertFalse(key.isBlank());
        ConfigService config = mock(ConfigService.class);
        when(config.getAiConfigs()).thenReturn(Map.of(
                "BASE_URL", "https://api.minimax.cn/v1", "API_KEY", key, "MODEL", "MiniMax-M3"));
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("resume.db"));
        ResumeService service = new ResumeService(source, new AiService(config, null));
        service.initialize();
        String content = """
                测试候选人
                项目经历
                旅行助手
                • 设计工具调用流程，调用地图接口取得地点及路线。
                • 支持用户更新偏好和局部调整行程。

                知识库
                • 校验引用与原始段落的一致性，拒绝无来源的引用。
                • 保留无效引用样例并记录模型解析失败。
                """;
        var master = service.create("虚构联调母版", content);
        var review = service.analyze(master.id(), master.revision(), "Agent 产品经理",
                "设计工具调用流程、接入地图接口、支持行程调整。", true);
        var quality = service.analyze(master.id(), master.revision(), "AI 质量产品经理",
                "校验引用与原始段落的一致性、识别无来源引用、记录解析失败。", true);
        assertFalse(review.analysis().summary().isBlank());
        assertFalse(review.analysis().plan().labels().isEmpty());
        assertFalse(quality.analysis().plan().labels().isEmpty());
        assertTrue(review.analysis().plan().requirements().stream().anyMatch(item -> item.evidenceLines().contains(4)));
        assertTrue(quality.analysis().plan().requirements().stream().anyMatch(item -> item.evidenceLines().contains(8)));
        assertEquals(content, review.sourceContent());
        assertEquals(content, review.content());
        assertEquals(content, service.document(master.id()).content());
        Path report = Path.of("build", "resume-minimax-check", "report.json");
        Files.createDirectories(report.getParent());
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(report.toFile(), Map.of(
                "model", "MiniMax-M3", "baseUrl", "https://api.minimax.cn/v1",
                "syntheticSource", content, "analysis", review.analysis(), "qualityAnalysis", quality.analysis(),
                "factWarnings", review.factWarnings(), "masterUnchanged", true));
    }
}
