package com.getjobs.application.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

class ResumeResearchCaseTest {
    private static final String CASE = """
            ### 案例：Red Hat／Docling 文档编辑
            Ryan Fernandes 是 Red Hat 的 AI 工程实习生。
            开发检索工具，维护者合并。 [合并记录](https://github.com/docling-project/docling-mcp/pull/40)
            搭建原型，试用耗时略超 10 分钟，估计节时 80%。 [署名复盘](https://developers.redhat.com/articles/example)
            """;
    private static final String RESPONSE = """
            {"person":"Ryan Fernandes","company":"Red Hat","role":"AI 工程实习生","project":"Docling 文档编辑",
             "work":[{"title":"锚点检索","body":"开发文档检索工具，经维护者合并。",
                      "missingEvidence":"待补准确率对比和基线。","evidenceLines":[3]},
                     {"title":"原型试用","body":"搭建文档编辑原型并完成试用。",
                      "missingEvidence":"待补统一口径下的表格修复通过率。","evidenceLines":[4]}]}
            """;

    @Test void importsPanelMarkdownAndKeepsTimingInItsEvidence() {
        AiService ai = mock(AiService.class);
        when(ai.isConfigured()).thenReturn(true);
        when(ai.sendRequest(contains("每条正式简历条目都写出有证据的改善幅度"))).thenReturn(RESPONSE);
        var draft = new ResumeResearchCase(ai).generate("# 已选项目案例\n\n" + CASE, "文档处理测试");
        assertEquals("Ryan Fernandes｜Red Hat｜AI 工程实习生｜Docling 文档编辑", draft.heading());
        assertEquals(2, draft.work().size());
        assertTrue(draft.work().get(1).evidence().getFirst().text().contains("80%"));
        assertFalse(draft.work().get(1).body().contains("80%"));
        assertEquals("https://github.com/docling-project/docling-mcp/pull/40",
                draft.work().getFirst().evidence().getFirst().sources().getFirst());
    }

    @Test void signedReferenceKeepsTheReviewedJdAndNormalizesTheMetricLabel(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        var service = new ResumeResearchCase(mock(AiService.class));
        byte[] key = new byte[32];
        org.springframework.test.util.ReflectionTestUtils.setField(service, "handoffKey",
                java.nio.file.Files.write(directory.resolve("handoff.key"), key));
        String jd = "核对知识库的引用。";
        String digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(jd.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        String json = """
                {"schemaVersion":1,"kind":"reference","refType":"daily","project":"知识库评测","jdDigest":"%s",
                 "items":[{"title":"引用核验","action":"核对段落。（示例数据：示例：复核 10 条）","basis":"模拟示例"}]}
                """.formatted(digest);
        var reference = signed(json, key);
        var draft = service.generate(reference, jd);
        assertEquals("daily", draft.referenceType());
        assertEquals("核对段落。（示例数据：复核 10 条）", draft.work().getFirst().body());
        assertThrows(ResponseStatusException.class, () -> service.generate(reference, "另一份 JD"));
    }

    @Test void importsSimulatedRagTextAndKeepsScoringInEvidence() {
        AiService ai = mock(AiService.class);
        var draft = new ResumeResearchCase(ai).generate("""
                # 已选项目案例
                ### 案例：独立模拟练习／企业知识库问答
                - 核验 C2：检索验收。假设设计 50 条用例，分别核对检索命中和回答引用 ｜ 模拟测算：可答题通过率从 70% 到 85% ｜ 测算口径：同一组 40 题分别命中 28 题和 34 题
                """, "");
        assertEquals("企业知识库问答｜独立模拟项目", draft.heading());
        assertEquals("检索验收", draft.work().getFirst().title());
        assertEquals("设计 50 条用例，分别核对检索命中和回答引用。模拟测算：可答题通过率从 70% 到 85%。",
                draft.work().getFirst().body());
        assertTrue(draft.work().getFirst().evidence().getFirst().text().contains("28 题"));
        verifyNoInteractions(ai);
    }

    @Test void structuredHandoffRequiresThreePassedItems(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        String json = """
                {"schemaVersion":1,"kind":"simulation","project":"数字营销",
                "items":[
                {"capabilityId":"C1","title":"竞品拆解","action":"分析推广素材","metric":"核对 24 条","basis":"6 个竞品各 4 条","reviewStatus":"passed"},
                {"capabilityId":"C2","title":"邮件测试","action":"比较两组点击表现","metric":"点击率 3% 到 4.5%","basis":"每组 400 人","reviewStatus":"passed"},
                {"capabilityId":"C3","title":"漏斗诊断","action":"核对渠道事件","metric":"复核 8 组","basis":"按投放单元计","reviewStatus":"passed"}]}
                """;
        var service = new ResumeResearchCase(mock(AiService.class));
        byte[] key = new byte[32];
        var keyPath = java.nio.file.Files.write(directory.resolve("handoff.key"), key);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "handoffKey", keyPath);
        var draft = service.generate(signed(json, key), "");
        assertEquals(3, draft.work().size());
        String targetJson = json.replace("\"project\":\"数字营销\",",
                "\"project\":\"数字营销\",\"companyContext\":{\"type\":\"target\",\"companies\":[\"Microsoft\"]},");
        var targeted = service.generate(signed(targetJson, key), "");
        assertEquals("目标企业：Microsoft｜数字营销｜独立模拟项目", targeted.heading());
        assertEquals(draft.work(), targeted.work());
        var withRole = service.generate(signed(targetJson.replace("\"project\":",
                "\"role\":\"数字营销实习生\",\"project\":"), key), "");
        assertEquals("目标企业：Microsoft｜数字营销实习生｜数字营销｜独立模拟项目", withRole.heading());
        assertEquals(draft.work(), withRole.work());
        assertTrue(withRole.notice().contains("虚构写作示例"));
        var referenced = service.generate(signed(targetJson.replace("\"target\"", "\"job_reference\""), key), "");
        assertEquals("岗位参照企业：Microsoft｜数字营销｜独立模拟项目", referenced.heading());
        assertEquals(draft.work(), referenced.work());
        byte[] wrongKey = key.clone();
        wrongKey[0] = 1;
        assertThrows(ResponseStatusException.class, () -> service.generate(signed(json, wrongKey), ""));
        assertThrows(ResponseStatusException.class, () -> service.generate(json, ""));
        assertEquals("每组 400 人", draft.work().get(1).evidence().getFirst().text());
        assertFalse(draft.work().get(1).body().contains("400"));
        String longBasis = "每组 400 人，固定受众与归因口径。".repeat(60);
        var technicalDraft = service.generate(signed(json.replace("每组 400 人", longBasis), key), "");
        assertEquals(draft.work().get(1).body(), technicalDraft.work().get(1).body());
        assertEquals(longBasis, technicalDraft.work().get(1).evidence().getFirst().text());
        assertThrows(ResponseStatusException.class, () -> service.generate(signed(json.replace("passed", "rejected"), key), ""));
        assertThrows(ResponseStatusException.class, () -> service.generate(signed(json.replace("C3", "C2"), key), ""));
    }

    private static String signed(String json, byte[] key) throws Exception {
        var content = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"));
        return "{\"payload\":\"" + java.util.Base64.getEncoder().encodeToString(content)
                + "\",\"signature\":\"" + java.util.HexFormat.of().formatHex(mac.doFinal(content)) + "\"}";
    }

    @Test void rejectsTimeDerivedNumbersDisguisedAsQualityAndInvalidTitle() {
        assertThrows(ResponseStatusException.class, () -> ResumeResearchCase.readDraft(
                RESPONSE.replace("完成试用", "将准确率提高 80%"), CASE, CASE.split("\\R")));
        assertThrows(ResponseStatusException.class, () -> ResumeResearchCase.readDraft(
                RESPONSE.replace("锚点检索", "检索"), CASE, CASE.split("\\R")));
    }

    @Test void rejectsMultipleSelectedCasesBeforeSendingAnythingToTheModel() {
        AiService ai = mock(AiService.class);
        assertThrows(ResponseStatusException.class,
                () -> new ResumeResearchCase(ai).generate("# 已选项目案例\n" + CASE + "\n" + CASE, ""));
        verifyNoInteractions(ai);
    }

    @Test void keepsCompanyAndAcceptsCommonProductAndDesignActions() {
        String input = """
                ### 案例：样例公司／设计原型
                Alex Sample 是样例公司的产品实习生。
                收集用户反馈，重新设计导航并展示方案。 [原始材料](https://example.com/internship)
                """;
        String response = """
                {"person":"Alex Sample","company":"样例公司","role":"产品实习生","project":"设计原型",
                 "work":[{"title":"反馈收集","body":"收集用户反馈。","missingEvidence":"待补采纳率。","evidenceLines":[3]},
                          {"title":"导航重构","body":"重新设计导航。","missingEvidence":"待补任务完成率。","evidenceLines":[3]},
                          {"title":"方案展示","body":"展示设计方案。","missingEvidence":"待补评审记录。","evidenceLines":[3]}]}
                """;
        assertEquals("Alex Sample｜样例公司｜产品实习生｜设计原型",
                ResumeResearchCase.readDraft(response, input, input.split("\\R")).heading());
    }
}
