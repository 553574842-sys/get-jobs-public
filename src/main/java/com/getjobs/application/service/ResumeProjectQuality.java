package com.getjobs.application.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Pattern;

/** Checks the project structure and metrics required for generated experiences. */
public final class ResumeProjectQuality {
    static final String LABEL = "\\p{IsHan}{4}";
    static final Pattern LEAD = Pattern.compile("^(" + LABEL + ")[：:]\\s*(\\S.*)$");
    private static final Pattern PERCENT = Pattern.compile("(?<![\\d.])([+-]?\\d+(?:\\.\\d+)?)\\s*[%％]");
    private static final Pattern SECTION = Pattern.compile("(?i)^(?:项目经历|个人项目|项目经验|项目实践|更多产品实践|更多项目|补充实践|AI应用与产品实践|projects|personal projects|selected work|more projects|further exploration)(?:[：:]|\\s.*)?$");
    private static final Pattern NUMBERED = Pattern.compile("^\\d{1,2}[.、]?\\s+\\S.*$");
    private static final Pattern FOOTER = Pattern.compile(".*\\s\\d+\\s*/\\s*\\d+\\s*$");
    private static final Pattern BACKGROUND = Pattern.compile("^(?:企业背景(?:与练习方向)?|企业参考|公司背景|背景企业|岗位练习方向)[：:].+");

    public record Issue(String project, int line, String code, String message) {}
    public record Project(String title, int line, List<Integer> bullets, int percentagePoints) {}
    public record Report(boolean passed, List<Project> projects, List<Issue> issues) {}
    private record Point(int line, StringBuilder text) {}
    private static final class Entry {
        final String title;
        final int line;
        final List<Point> points = new ArrayList<>();
        Entry(String title, int line) { this.title = title; this.line = line; }
    }

    private ResumeProjectQuality() {}

    static String text(String line) {
        return ResumeProjectPlan.headingText(line).replace("**", "").replace("__", "").strip();
    }

    static boolean projectSection(String line) { return SECTION.matcher(text(line)).matches(); }

    public static Report inspect(String content) {
        String[] lines = (content == null ? "" : content).split("\\r\\n|\\r|\\n", -1);
        var entries = new ArrayList<Entry>();
        Entry current = null;
        boolean inSection = false;
        boolean blank = false;
        int sectionLine = 0;
        String sectionTitle = "";
        var issues = new ArrayList<Issue>();
        for (int i = 0; i < lines.length; i++) {
            String line = text(lines[i]);
            if (projectSection(line)) {
                if (current != null) entries.add(current);
                current = null; inSection = true; sectionLine = i + 1; sectionTitle = line; blank = false;
                // A bilingual heading may be repeated on the following line.
                if (i + 1 < lines.length && text(lines[i + 1]).matches("(?i)personal projects|selected work|more projects|further exploration")) i++;
                continue;
            }
            if (!inSection) continue;
            // Background metadata remains in the document but is not an empty project.
            if (BACKGROUND.matcher(line).matches()) continue;
            if (boundary(line) || lines[i].strip().matches("^#{1,2}\\s+.*")) {
                if (current != null) entries.add(current);
                else issues.add(new Issue(sectionTitle, sectionLine, "UNPARSED", "未识别到项目，请按项目名称和要点分别分行。"));
                current = null; inSection = false; continue;
            }
            if (line.isBlank()) { blank = true; continue; }
            if (FOOTER.matcher(line).matches() || line.startsWith("以下均为个人项目") || line.startsWith("以下项目")) continue;
            var bullet = ResumeProjectPlan.BULLET.matcher(line);
            if (bullet.matches()) {
                if (current == null) current = new Entry("未命名项目", i + 1);
                current.points.add(new Point(i + 1, new StringBuilder(bullet.group(1))));
            } else {
                boolean nextBullet = i + 1 < lines.length && ResumeProjectPlan.BULLET.matcher(text(lines[i + 1])).matches();
                boolean title = lines[i].strip().startsWith("### ") || NUMBERED.matcher(line).matches()
                        || current != null && !current.points.isEmpty() && nextBullet
                        && (blank || current.points.getLast().text().toString().matches("(?s).*[。；.!;]$"));
                if (current == null || title) {
                    if (current != null) entries.add(current);
                    current = new Entry(line, i + 1);
                } else if (!current.points.isEmpty()) {
                    current.points.getLast().text().append(' ').append(line);
                }
                // Lines between a project title and its first bullet are date/role metadata.
            }
            blank = false;
        }
        if (current != null) entries.add(current);
        else if (inSection) issues.add(new Issue(sectionTitle, sectionLine, "UNPARSED", "未识别到项目，请按项目名称和要点分别分行。"));

        var projects = new ArrayList<Project>();
        var usedBodies = new HashMap<String, Entry>();
        var usedProjects = new HashMap<String, Entry>();
        for (Entry entry : entries) {
            int count = entry.points.size();
            if (count < 3 || count > 4) issues.add(new Issue(entry.title, entry.line, "POINT_COUNT", "现有 " + count + " 条要点，须整理为 3–4 条独立工作；材料不足时补充实际工作。"));
            var labels = new HashSet<String>();
            var bodies = new HashSet<String>();
            var projectBody = new StringBuilder();
            int percentages = 0;
            for (Point point : entry.points) {
                String body = point.text().toString();
                var lead = LEAD.matcher(body);
                if (!lead.matches()) issues.add(new Issue(entry.title, point.line(), "LABEL", "要点须以四字能力标签和冒号开头。"));
                else {
                    if (!labels.add(lead.group(1))) issues.add(new Issue(entry.title, point.line(), "DUPLICATE_LABEL", "同一项目内的四字标签须不同。"));
                    body = lead.group(2);
                }
                if (!bodies.add(body.replaceAll("\\s+", ""))) issues.add(new Issue(entry.title, point.line(), "DUPLICATE_POINT", "工作要点重复，请保留独立贡献。"));
                String fingerprint = body.replaceAll("[\\p{P}\\p{Z}\\s]+", "");
                projectBody.append(fingerprint).append('\n');
                if (fingerprint.codePointCount(0, fingerprint.length()) >= 12) {
                    Entry previous = usedBodies.putIfAbsent(fingerprint, entry);
                    if (previous != null && previous.line != entry.line)
                        issues.add(new Issue(entry.title, point.line(), "CROSS_PROJECT_DUPLICATE", "正文与「" + previous.title + "」重复，请按本项目的实际场景、个人工作和交付物分别整理。"));
                }
                if (PERCENT.matcher(body).find()) percentages++;
            }
            if (!entry.points.isEmpty()) {
                Entry previous = usedProjects.putIfAbsent(projectBody.toString(), entry);
                if (previous != null) issues.add(new Issue(entry.title, entry.line, "DUPLICATE_PROJECT", "整组工作与「" + previous.title + "」相同，请核对是否误复制了项目内容。"));
            }
            if (percentages < 2) issues.add(new Issue(entry.title, entry.line, "PERCENT_COUNT", "现有 " + percentages + " 条含百分比，至少两条须有不同指标及原始依据；缺少数据时补充基线、结果或分子/分母，禁止凑数。"));
            projects.add(new Project(entry.title, entry.line, entry.points.stream().map(Point::line).toList(), percentages));
        }
        return new Report(issues.isEmpty(), List.copyOf(projects), List.copyOf(issues));
    }

    private static boolean boundary(String line) {
        return ResumePdfService.isHeading(line) || line.matches("(?i)^(教育经历|教育背景|教育与研究|工作经历|实习经历|技能与语言|专业技能|个人简介|荣誉奖项|公开案例参考|核验底稿)(?:\\s.*)?$");
    }

    public static void requireReady(String content) {
        var report = inspect(content);
        if (!report.passed()) {
            String detail = report.issues().stream().map(issue -> "「" + issue.project() + "」第 " + issue.line() + " 行：" + issue.message())
                    .collect(java.util.stream.Collectors.joining("\n"));
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "项目检查未通过，原材料已保留：\n" + detail);
        }
    }
}
