package com.getjobs.application.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

final class ResumeExperienceDraft {
    private static final Pattern POINT = Pattern.compile("^(\\p{IsHan}{4})[：:]\\s*(.+)$");
    private static final Pattern PROJECT_HEADING = Pattern.compile("(?i)^#{1,2}\\s+(项目经历|个人项目|项目经验|项目实践|projects|personal projects)[：:]?$");
    private static final Pattern REVIEW_NOTE = Pattern.compile("(?:^|[，；。:：])\\s*(?:待补|待核验)");
    private static final Pattern PERCENT = Pattern.compile("(?<![\\d.])([+-]?\\d{1,8}(?:\\.\\d{1,6})?)\\s*[%％]");
    private static final Pattern RATIO = Pattern.compile("(?<![\\d.])(\\d{1,10})\\s*[/／]\\s*(\\d{1,10})(?![\\d.])");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private ResumeExperienceDraft() {}

    private record Answer(String markdown, List<Evidence> evidence, String missing) {}
    private record Evidence(String project, String excerpt, List<Metric> metrics) {}
    private record Metric(String point, String name, String quote) {}
    private record Point(String label, String text, List<BigDecimal> percentages) {}
    private record Project(String name, List<Point> points) {}

    static String read(ObjectMapper json, String raw, String experience) {
        Answer answer;
        try {
            String text = raw.strip();
            if (text.startsWith("```") && text.endsWith("```") && text.indexOf('\n') >= 0)
                text = text.substring(text.indexOf('\n') + 1, text.length() - 3).strip();
            answer = json.readValue(text, Answer.class);
        } catch (JsonProcessingException error) {
            throw invalid("输出未包含可核验的结构");
        }
        if (answer == null) throw invalid("模型没有返回草稿");
        if (answer.markdown() == null || answer.markdown().isBlank()) {
            if (answer.missing() != null && !answer.missing().isBlank())
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "经历资料待补："+ answer.missing().strip());
            throw invalid("缺少简历正文");
        }
        if (answer.markdown().length() > ResumeService.MAX_TEXT || answer.evidence() == null)
            throw invalid("草稿过长或缺少项目证据");

        String input = compact(experience);
        for (Project project : projects(answer.markdown())) {
            var proof = answer.evidence().stream().filter(item -> item != null && project.name().equals(item.project())).findFirst()
                    .orElseThrow(() -> invalid("缺少「" + project.name() + "」的原始证据"));
            String excerpt = compact(proof.excerpt());
            if (!excerpt.contains(compact(project.name())) || !input.contains(excerpt) || proof.metrics() == null)
                throw invalid("「" + project.name() + "」的项目证据与原资料不符");
            Set<String> usedMetrics = new HashSet<>();
            Set<String> usedQuotes = new HashSet<>();
            for (Point point : project.points()) {
                if (point.percentages().isEmpty()) continue;
                var metric = proof.metrics().stream().filter(item -> item != null && point.label().equals(item.point())).findFirst()
                        .orElseThrow(() -> invalid("「" + point.label() + "」缺少百分比依据"));
                String name = compact(metric.name());
                String quote = compact(metric.quote());
                if (name.length() < 2 || !compact(point.text()).contains(name) || !quote.contains(name)
                        || !excerpt.contains(quote) || !usedMetrics.add(name) || !usedQuotes.add(quote)
                        || !point.percentages().stream().allMatch(value -> supported(value, quote)))
                    throw invalid("「" + project.name() + "／" + point.label() + "」的百分比缺少独立且可追溯的指标");
            }
        }
        return answer.markdown().strip();
    }

    static void requireStructure(String markdown) {
        projects(markdown);
    }

    static void requireSource(String markdown, String experience) {
        if (experience == null || experience.isBlank() || experience.length() > 16_000)
            throw invalid("请提供生成时的原始经历材料，保存和导出前需重新核对数字依据");
        String input = compact(experience);
        String body = markdown.split("(?m)^##\\s*核验底稿\\s*$", 2)[0];
        if (experience.matches("(?s).*(?:独立模拟|合成测试|虚构测试|虚构样例).*")) {
            String first = body.strip().lines().findFirst().orElse("");
            if (!first.matches(".*(?:模拟|合成|虚构).*"))
                throw invalid("原材料为模拟测试，姓名或首行必须保留模拟标识");
        }
        var parsed = projects(markdown);
        for (Project project : parsed) {
            int start = projectStart(input, project.name());
            if (start < 0) throw invalid("原始材料中找不到项目「" + project.name() + "」，请保留原名或补充对应材料");
            int end = input.length();
            for (Project other : parsed) {
                int next = projectStart(input, other.name());
                if (next > start && next < end) end = next;
            }
            String excerpt = input.substring(start, end);
            for (Point point : project.points()) {
                if (!point.percentages().stream().allMatch(value -> supported(value, excerpt)))
                    throw invalid("「" + project.name() + "／" + point.label() + "」含原项目材料未提供的百分比，请核对基线、结果及分子/分母");
            }
        }
    }

    private static int projectStart(String source, String name) {
        String text = compact(name);
        int explicit = source.indexOf("项目：" + text);
        if (explicit < 0) explicit = source.indexOf("项目:" + text);
        return explicit >= 0 ? explicit + 3 : source.indexOf(text);
    }

    private static List<Project> projects(String markdown) {
        ResumeProjectQuality.requireReady(markdown);
        var lines = markdown.lines().map(String::strip).filter(line -> !line.isBlank())
                .map(line -> line.replace("**", "")).toList();
        if (lines.stream().filter(line -> PROJECT_HEADING.matcher(line).matches()).count() != 1)
            throw invalid("简历正文需要且只能有一个「项目经历」栏");
        var projectRows = ResumeProjectQuality.inspect(String.join("\n", lines)).projects();
        if (projectRows.size() < 2)
            throw invalid("需要在「项目经历」中写至少两个独立项目，每个项目标题下直接列出条目");
        List<Project> projects = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (var source : projectRows) {
            String name = source.title().split("[｜|]", 2)[0].strip();
            if (!names.add(name) || source.bullets().size() < 3 || source.bullets().size() > 4)
                throw invalid("「" + name + "」须有 3–4 个独立条目，项目名称不得重复");
            List<Point> points = new ArrayList<>();
            Set<String> labels = new HashSet<>();
            for (int line : source.bullets()) {
                var bullet = ResumeProjectPlan.BULLET.matcher(lines.get(line - 1));
                if (!bullet.matches()) throw invalid("项目条目格式无效");
                var lead = POINT.matcher(bullet.group(1));
                if (!lead.matches() || !labels.add(lead.group(1))) throw invalid("每条需有不重复的四字能力标题");
                String content = lead.group(2);
                if (!ResumeResearchCase.startsWithAction(content))
                    throw invalid("「" + name + "／" + lead.group(1) + "」正文须以具体动作开头，例如设计、搭建、整理或交付");
                if (REVIEW_NOTE.matcher(content).find())
                    throw invalid("「" + name + "」的待补材料应放入核验底稿");
                points.add(new Point(lead.group(1), content, percentages(content)));
            }
            if (points.stream().filter(point -> !point.percentages().isEmpty()).count() < 2)
                throw invalid("「" + name + "」至少两条须包含百分比指标");
            projects.add(new Project(name, points));
        }
        return projects;
    }

    static boolean hasMeasuredInput(String experience) {
        return PERCENT.matcher(experience).find() || RATIO.matcher(experience).find();
    }

    private static List<BigDecimal> percentages(String text) {
        return PERCENT.matcher(text).results().map(item -> new BigDecimal(item.group(1))).toList();
    }

    private static boolean supported(BigDecimal value, String quote) {
        if (percentages(quote).stream().anyMatch(percent -> percent.compareTo(value) == 0)) return true;
        var ratios = RATIO.matcher(quote);
        while (ratios.find()) {
            var denominator = new BigDecimal(ratios.group(2));
            if (denominator.signum() > 0 && new BigDecimal(ratios.group(1)).multiply(HUNDRED)
                    .divide(denominator, Math.max(0, value.scale()), RoundingMode.HALF_UP).compareTo(value) == 0)
                return true;
        }
        return false;
    }

    private static String compact(String text) {
        return text == null ? "" : text.replaceAll("\\s+", "");
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }
}
