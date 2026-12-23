package com.getjobs.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ResumeExperienceDraftTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SOURCE = """
            项目：知识库原型
            完成率由 60% 到 80%。正确率为 7/10 和 9/10。
            项目：订单分析台
            匹配率由 71% 到 90%。识别率由 50% 到 96%。
            """;
    private static final String MARKDOWN = """
            # 姓名
            ## 项目经历
            ### 知识库原型
            - **任务拆解**：调整检索任务，完成率由 60% 升至 80%。
            - **证据引用**：补充引用锚点，正确率由 70% 升至 90%。
            - **交付归档**：保存原型、规则与回归用例。
            ### 订单分析台
            - **口径核对**：核对订单台账，匹配率由 71% 升至 90%。
            - **异常定位**：优化异常排查，识别率由 50% 升至 96%。
            - **看板交付**：交付看板与指标说明。
            ## 核验底稿
            保留测试记录。
            """;

    @Test void acceptsMultipleProjectsWithIndependentPercentagesAndTraceableRatios() throws Exception {
        assertEquals(MARKDOWN.strip(), ResumeExperienceDraft.read(JSON, response(MARKDOWN), SOURCE));
    }

    @Test void rejectsProjectsBelowItemAndPercentageThresholds() {
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.requireStructure(
                MARKDOWN.replace("- **看板交付**：交付看板与指标说明。\n", "")));
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.requireStructure(
                MARKDOWN.replace("识别率由 50% 升至 96%", "记录异常")));
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.requireStructure(
                MARKDOWN.substring(0, MARKDOWN.indexOf("### 订单分析台"))));
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.requireStructure(
                MARKDOWN.replace("## 核验底稿", "## 个人项目\n### 样例项目\n- 工作执行：验证。\n## 核验底稿")));
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.requireStructure(
                MARKDOWN.replace("保存原型、规则与回归用例。", "保存原型；待补验收证明。")));
    }

    @Test void rejectsUnsupportedPercentagesAndRepeatedMetrics() throws Exception {
        String unsupported = response(MARKDOWN.replace("90%。\n- **交付归档**", "99%。\n- **交付归档**"));
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.read(JSON, unsupported, SOURCE));
        String repeated = response(MARKDOWN.replace("正确率由 70% 升至 90%", "完成率由 60% 升至 80%"))
                .replace("\"name\":\"正确率\"", "\"name\":\"完成率\"")
                .replace("\"quote\":\"正确率为 7/10 和 9/10。\"", "\"quote\":\"完成率由 60% 到 80%。\"");
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.read(JSON, repeated, SOURCE));
    }

    @Test void acceptsCompanyBackgroundAndProjectMetadataWithoutInventingAnExtraProject() throws Exception {
        String markdown = MARKDOWN.replace("## 项目经历\n", "## 项目经历\n企业背景与练习方向：causaLens｜AI产品经理（独立模拟，非真实任职）\n")
                .replace("### 知识库原型\n", "### 知识库原型\n企业背景：causaLens（仅背景）\n")
                .replace("### 订单分析台\n", "### 订单分析台\n公司背景：公开企业，独立练习\n");
        assertEquals(markdown.strip(), ResumeExperienceDraft.read(JSON, response(markdown), SOURCE));
        assertEquals(2, ResumeProjectQuality.inspect(markdown).projects().size());
        assertTrue(markdown.contains("非真实任职"));
    }

    @Test void backgroundMetadataCannotHideARealProjectWithNoWorkPoints() {
        String empty = MARKDOWN.replace("### 订单分析台", "### 空白项目\n企业背景：公开企业\n### 订单分析台");
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.requireStructure(empty));
    }

    @Test void finalValidationRechecksEditedPercentagesAgainstTheOriginalProjectMaterial() {
        assertDoesNotThrow(() -> ResumeExperienceDraft.requireSource(MARKDOWN, SOURCE));
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.requireSource(MARKDOWN, null));
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.requireSource(MARKDOWN.replace("80%", "99%"), SOURCE));
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.requireSource(MARKDOWN.replace("80%", "96%"), SOURCE));
    }

    @Test void simulatedSourcesCannotLoseTheirFirstLineMarker() {
        String source = "独立模拟测试，非真实任职。\n" + SOURCE;
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.requireSource(MARKDOWN, source));
        assertDoesNotThrow(() -> ResumeExperienceDraft.requireSource(MARKDOWN.replace("# 姓名", "# 姓名（独立模拟）"), source));
    }

    @Test void contextualOpeningsCannotReplaceAnActionVerb() {
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.requireStructure(MARKDOWN.replace("调整检索任务", "围绕检索任务")));
        assertThrows(ResponseStatusException.class, () -> ResumeExperienceDraft.requireStructure(MARKDOWN.replace("保存原型", "面向原型")));
    }

    private static String response(String markdown) throws Exception {
        return JSON.writeValueAsString(Map.of("markdown", markdown, "missing", "", "evidence", List.of(
                Map.of("project", "知识库原型", "excerpt", "项目：知识库原型\n完成率由 60% 到 80%。正确率为 7/10 和 9/10。", "metrics", List.of(
                        Map.of("point", "任务拆解", "name", "完成率", "quote", "完成率由 60% 到 80%。"),
                        Map.of("point", "证据引用", "name", "正确率", "quote", "正确率为 7/10 和 9/10。"))),
                Map.of("project", "订单分析台", "excerpt", "项目：订单分析台\n匹配率由 71% 到 90%。识别率由 50% 到 96%。", "metrics", List.of(
                        Map.of("point", "口径核对", "name", "匹配率", "quote", "匹配率由 71% 到 90%。"),
                        Map.of("point", "异常定位", "name", "识别率", "quote", "识别率由 50% 到 96%。"))))));
    }
}
