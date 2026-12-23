package com.getjobs.application.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ResumeExperienceResearchReportTest {
    private static final String OVERVIEW = """
            - 必核能力 C1：质量核验，有可核对的交付标准
            - 必核能力 C2：场景验证，有实测数据
            - JD 来源：甲企业 ｜ [职位](https://example.com/jobs/1)
            - JD 来源：乙企业 ｜ [职位](https://example.com/jobs/2)
            - JD 来源：丙企业 ｜ [职位](https://example.com/jobs/3)
            """;
    private static final String CASE = """
            ### 案例：选中企业／样本项目
            - 选中企业：选中企业
            - 世界500强：2025年第12名 [官方榜单](https://fortune.com/ranking/global500/2025/)
            - 核验 C1：规则核验，交付验证记录 ｜ 实测：通过率 88% ｜ 团队 ｜ [项目](https://example.com/work/1)
            - 核验 C2：场景覆盖，交付验证记录 ｜ 实测：覆盖 12 个场景 ｜ 团队 ｜ [项目](https://example.com/work/2)
            """;

    @Test void onlyEmitsCasesCoveringAllRequiredAbilitiesWithMeasuredEvidence() {
        String duplicate = CASE.replace("核验 C2", "核验 C1").replace("／样本项目", "／重复");
        String simulated = CASE.replace("覆盖 12 个", "模拟覆盖 12 个").replace("／样本项目", "／模拟");
        String result = verify("通过核验的案例共 3 个。\n" + OVERVIEW + CASE + duplicate + simulated);
        assertTrue(result.contains("通过核验的案例共 1 个"));
        assertFalse(result.contains("通过核验的案例共 3 个"));
        assertTrue(result.contains("／样本项目"));
        assertFalse(result.contains("／重复"));
        assertFalse(result.contains("／模拟"));
    }

    @Test void rejectsCasesWithoutEnoughOfficialJdsOrMatchingCompanyAndFortuneYear() {
        assertFalse(verify(OVERVIEW.replace("- JD 来源：丙企业 ｜ [职位](https://example.com/jobs/3)\n", "") + CASE)
                .contains("### 案例："));
        assertFalse(verify(OVERVIEW + CASE.replace("- 选中企业：选中企业", "- 选中企业：其它企业")).contains("### 案例："));
        assertFalse(verify(OVERVIEW + CASE.replace("2025年第12", "2026年第12")).contains("### 案例："));
        assertFalse(verify(OVERVIEW + CASE.replace("第12名", "第501名")).contains("### 案例："));
    }

    @Test void allowsClearlyLabeledSimulationOnlyWithIndependentReview() {
        String simulation = CASE.replace(
                "实测：覆盖 12 个场景 ｜ 团队 ｜ [项目](https://example.com/work/2)",
                "模拟测算：核对 12 个场景 ｜ 测算口径：按 3 类场景，每类 4 个用例");
        String result = verify(OVERVIEW + simulation);
        assertTrue(result.contains("通过核验的案例共 1 个"));
        assertTrue(result.contains("模拟测算：核对 12 个场景"));

        String rejected = ResumeExperienceResearchReport.verify(OVERVIEW + simulation, List.of("选中企业"),
                true, "2024", "2025", true, "- 复核 1：退回｜C2 的样本依据无法核对", "未收到复核决定");
        assertTrue(rejected.contains("独立量化复核未通过"));
        assertTrue(rejected.contains("C2 的样本依据无法核对"));
        assertFalse(rejected.contains("### 案例："));
    }

    private static String verify(String report) {
        return ResumeExperienceResearchReport.verify(report, List.of("选中企业"), true, "2024", "2025", true, """
                - 复核 1：通过｜C1 和 C2 的口径可核对
                - 复核 2：通过｜复查格式
                - 复核 3：通过｜复查格式
                """, "未收到复核决定");
    }
}
