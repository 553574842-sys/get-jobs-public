package com.getjobs.application.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class ResumeExperienceResearchReport {
    private static final String LINK = "\\[[^\\]\\r\\n]+\\]\\((https?://[^\\s)]+)\\)";
    private static final Pattern CARDS = Pattern.compile("(?m)(?=^### 案例：)");
    private static final Pattern CAPABILITY = Pattern.compile("(?m)^- 必核能力 (C[1-9][0-9]*)[：:]([^\\n]+)$");
    private static final Pattern JD_SOURCE = Pattern.compile("(?m)^- JD 来源[：:]([^｜\\n]+) ｜ " + LINK + "$");
    private static final Pattern CHECK = Pattern.compile("(?m)^- 核验 (C[1-9][0-9]*)[：:]([^｜\\n]+) ｜ 实测[：:]([^｜\\n]+) ｜ (个人|团队) ｜ " + LINK + "$");
    private static final Pattern SIMULATION = Pattern.compile("(?m)^- 核验 (C[1-9][0-9]*)[：:]([^｜\\n]+) ｜ 模拟测算[：:]([^｜\\n]+) ｜ 测算口径[：:]([^\\n]+)$");
    private static final Pattern REVIEW = Pattern.compile("(?m)^\\h*- 复核 ([1-9]\\d{0,3})[：:]\\h*(通过|退回)\\h*[｜|]\\h*([^\\n]+)$");
    private static final Pattern GAP = Pattern.compile("(?m)^- 证据缺口[：:]([^\\n]+)$");
    private static final Pattern METRIC = Pattern.compile("\\d+(?:[.,]\\d+)*\\s*(?:[%％]|个百分点|毫秒|秒|分钟|小时|条|项|份|个|次|倍|人|页|GB|MB|ms|kWh|吨|元)");
    private static final Pattern UNMEASURED = Pattern.compile("模拟|假设|目标值|计划|待验证|预计|榜单|排名|员工数|员工人数|公司人数");
    private static final Pattern COMPANY = Pattern.compile("(?m)^- 选中企业[：:]([^\\n]+)$");
    private static final Pattern FORTUNE = Pattern.compile("(?m)^- 世界500强[：:]([1-9]\\d{3})年第(\\d{1,3})名 \\[[^\\]\\n]+\\]\\(https://(?:www\\.)?fortune\\.com/[^\\s)]+\\)$");

    private ResumeExperienceResearchReport() {}

    static boolean hasCases(String report) {
        return CARDS.matcher(report).find();
    }

    static String reviewMaterial(String report) {
        return Arrays.stream(CARDS.split(report)).filter(block -> block.startsWith("### 案例："))
                .map(block -> block.lines().filter(line -> line.startsWith("### 案例：") || line.startsWith("- 核验 "))
                        .collect(Collectors.joining("\n")))
                .collect(Collectors.joining("\n\n"));
    }

    static String verify(String report, List<String> companies, boolean fortuneOnly, String start, String end,
                         boolean needsJobResearch, String review, String reviewIssue) {
        String[] blocks = CARDS.split(report.replace("\r\n", "\n"));
        String overview = blocks[0].startsWith("### 案例：") ? "" : blocks[0].strip();
        var cards = Arrays.stream(blocks).filter(block -> block.startsWith("### 案例：")).toList();
        var capabilities = CAPABILITY.matcher(overview).results().toList();
        var jobSources = JD_SOURCE.matcher(overview).results().toList();
        var log = new ArrayList<String>();
        log.add("## 核验日志");
        log.add("- 收到 " + cards.size() + " 张待核验案例。");
        GAP.matcher(overview).results().forEach(row -> log.add("- 调研记录：" + row.group(1).strip()));
        var errors = new ArrayList<String>();
        if (capabilities.isEmpty()) errors.add("未识别到可核对的岗位能力");
        var ids = new HashSet<String>();
        for (int i = 0; i < capabilities.size(); i++) {
            String id = capabilities.get(i).group(1);
            if (!id.equals("C" + (i + 1)) && errors.isEmpty())
                errors.add("岗位能力编号不连续或重复");
            ids.add(id);
        }
        if (needsJobResearch) {
            long employers = jobSources.stream().map(r -> r.group(1).strip().toLowerCase(Locale.ROOT)).distinct().count();
            long urls = jobSources.stream().map(r -> r.group(2)).distinct().count();
            log.add("- 已识别 " + employers + " 家雇主、" + urls + " 条官方岗位链接，要求至少各 3 个。");
            if (employers < 3 || urls < 3) errors.add("作为依据的官方岗位 JD 数量不足");
        }
        log.add("- 已识别 " + ids.size() + " 项必核能力。");

        Set<String> selected = companies.stream().map(name -> name.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        Map<Integer, String> decisions = new HashMap<>();
        var reviewRows = REVIEW.matcher(review.replace("\r\n", "\n"));
        while (reviewRows.find()) {
            int index = Integer.parseInt(reviewRows.group(1));
            String decision = reviewRows.group(2) + "。" + reviewRows.group(3).strip();
            decisions.merge(index, decision, (first, repeat) -> "退回。收到重复的复核决定");
        }
        var accepted = new ArrayList<String>();
        if (!errors.isEmpty()) log.add("- 拦截原因：" + String.join("；", errors) + "。");
        for (int index = 0; index < cards.size() && errors.isEmpty(); index++) {
            String card = cards.get(index);
            var measured = CHECK.matcher(card).results().toList();
            var simulated = SIMULATION.matcher(card).results().toList();
            Set<String> parsed = new HashSet<>();
            Set<String> covered = new HashSet<>();
            for (var row : measured) {
                parsed.add(row.group(1));
                String metric = row.group(3);
                if (METRIC.matcher(metric).find() && !UNMEASURED.matcher(metric).find()) covered.add(row.group(1));
            }
            for (var row : simulated) {
                parsed.add(row.group(1));
                if (METRIC.matcher(row.group(3)).find()) covered.add(row.group(1));
            }
            var reasons = new ArrayList<String>();
            var missing = ids.stream().filter(id -> !parsed.contains(id)).sorted().toList();
            if (!missing.isEmpty()) reasons.add(String.join("、", missing) + " 缺少可解析的核验行");
            var invalid = parsed.stream().filter(id -> !covered.contains(id)).sorted().toList();
            if (!invalid.isEmpty()) reasons.add(String.join("、", invalid) + " 的量化数值、单位或类型未通过");
            if (measured.size() + simulated.size() != parsed.size()) reasons.add("能力核验行重复");
            if (!ids.containsAll(parsed)) reasons.add("含能力清单以外的核验编号");
            var company = COMPANY.matcher(card);
            if (!selected.isEmpty() && (!company.find() || !selected.contains(company.group(1).strip().toLowerCase(Locale.ROOT))))
                reasons.add("企业字段缺失或与所选企业不一致");
            if (fortuneOnly && !hasValidRank(card, start, end)) reasons.add("缺少项目年份内可核对的世界 500 强排名");
            String label = "案例 " + (index + 1);
            String decision = decisions.getOrDefault(index + 1, "退回。" + reviewIssue);
            log.add("- " + label + " 的量化复核：" + decision);
            if (!decision.startsWith("通过。")) reasons.add("独立量化复核未通过");
            if (reasons.isEmpty()) {
                log.add("- " + label + " 通过。");
                accepted.add(card.strip());
            } else {
                log.add("- " + label + " 未通过：" + String.join("；", reasons) + "。");
            }
        }
        var summary = new ArrayList<String>();
        summary.add(accepted.isEmpty() ? "没有案例通过岗位能力覆盖与量化复核。"
                : "通过核验的案例共 " + accepted.size() + " 个。");
        summary.add("");
        if (errors.isEmpty()) capabilities.forEach(row -> summary.add(row.group()));
        jobSources.forEach(row -> summary.add(row.group()));
        summary.add("");
        summary.addAll(log);
        if (!accepted.isEmpty()) {
            summary.add("");
            summary.add(String.join("\n\n", accepted));
        }
        return String.join("\n", summary);
    }

    private static boolean hasValidRank(String card, String start, String end) {
        var record = FORTUNE.matcher(card);
        if (!record.find()) return false;
        int rank = Integer.parseInt(record.group(2));
        String year = record.group(1);
        return rank >= 1 && rank <= 500 && year.compareTo(start) >= 0 && year.compareTo(end) <= 0;
    }
}
