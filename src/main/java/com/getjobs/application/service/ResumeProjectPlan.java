package com.getjobs.application.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Project and bullet identifiers are line numbers in the immutable review snapshot. */
public final class ResumeProjectPlan {
    private static final Pattern PROJECT_SECTION = Pattern.compile("(?i)(项目经历|个人项目|项目经验|项目实践|projects|personal projects)[:：]?");
    private static final Pattern EDUCATION = Pattern.compile("(?i)(教育经历|教育背景|教育与研究|education)[:：]?");
    private static final Pattern EXPERIENCE = Pattern.compile("(?i)(工作经历|实习经历|experience|work experience)[:：]?");
    static final Pattern BULLET = Pattern.compile("^\\s*(?:[-*+·•▪●]\\s*|\\d{1,2}[.)、]\\s+)(\\S.*)$");
    private static final String LABEL = "[\\p{L}][\\p{L} ]{0,14}[\\p{L}]";
    static final Pattern LEAD = Pattern.compile("^(" + LABEL + ")[：:]\\s*(\\S.*)$");
    private static final Pattern BREAK = Pattern.compile("\\r\\n|\\r|\\n");

    public record Project(int line, String title, List<Integer> bullets) {}
    public record Requirement(String text, List<Integer> evidenceLines) {}
    public record Point(int line, String label) {}
    public record Choice(int line, List<Point> points) {}
    public record Plan(List<Requirement> requirements, Map<Integer, String> labels, List<Choice> selection, boolean educationFirst) {}
    record Section(int start, int end, List<Project> projects) {}
    private record EducationMove(int before, int from, int to) {}

    private ResumeProjectPlan() {}

    static Section find(String source) {
        String[] lines = BREAK.split(source, -1);
        for (int start = 0; start < lines.length; start++) {
            if (!PROJECT_SECTION.matcher(headingText(lines[start])).matches()) continue;
            int end = sectionEnd(lines, start);
            while (end > start + 1 && lines[end - 1].isBlank()) end--;
            List<Project> projects = new ArrayList<>();
            for (int i = start + 1; i < end;) {
                if (lines[i].isBlank()) { i++; continue; }
                int titleLine = i++;
                String title = headingText(lines[titleLine]);
                if (title.length() > 160 || BULLET.matcher(title).matches()) return null;
                List<Integer> bullets = new ArrayList<>();
                while (i < end && BULLET.matcher(lines[i]).matches()) bullets.add(++i);
                if (bullets.isEmpty()) return null;
                projects.add(new Project(titleLine + 1, title, List.copyOf(bullets)));
            }
            if (!projects.isEmpty()) return new Section(start, end, List.copyOf(projects));
        }
        return null;
    }

    private static int sectionEnd(String[] lines, int start) {
        int depth = headingDepth(lines[start]);
        for (int end = start + 1; end < lines.length; end++) {
            int nextDepth = headingDepth(lines[end]);
            if (ResumePdfService.isHeading(headingText(lines[end]))
                    || nextDepth > 0 && nextDepth <= (depth == 0 ? 2 : depth)) return end;
        }
        return lines.length;
    }

    private static EducationMove educationMove(String[] lines) {
        int firstExperience = -1;
        for (int i = 1; i < lines.length; i++) {
            String title = headingText(lines[i]);
            if (EDUCATION.matcher(title).matches()) {
                int end = sectionEnd(lines, i);
                if (firstExperience >= 0 && i + 1 < end) return new EducationMove(firstExperience, i, end);
                return null;
            }
            if (firstExperience < 0 && (EXPERIENCE.matcher(title).matches() || PROJECT_SECTION.matcher(title).matches()))
                firstExperience = i;
        }
        return null;
    }

    static boolean canMoveEducation(String content) {
        return educationMove(BREAK.split(content, -1)) != null;
    }

    static String moveEducation(String content) {
        String[] lines = BREAK.split(content, -1);
        var move = educationMove(lines);
        if (move == null) return content;
        int[] offsets = new int[lines.length + 1];
        var breaks = BREAK.matcher(content);
        String newline = "\n";
        for (int line = 1; breaks.find(); line++) {
            offsets[line] = breaks.end();
            newline = breaks.group();
        }
        offsets[lines.length] = content.length();
        int before = offsets[move.before()], from = offsets[move.from()], to = offsets[move.to()];
        String education = content.substring(from, to);
        if (!education.endsWith("\n") && !education.endsWith("\r")) education += newline;
        return content.substring(0, before) + education + content.substring(before, from) + content.substring(to);
    }

    static String headingText(String line) {
        return line.strip().replaceFirst("^#{1,6}\\s+", "");
    }

    private static int headingDepth(String line) {
        String text = line.strip();
        int space = text.indexOf(' ');
        return space > 0 && text.substring(0, space).matches("#{1,6}") ? space : 0;
    }

    static String sourceLabel(String line) {
        var bullet = BULLET.matcher(line);
        if (!bullet.matches()) return "";
        var lead = LEAD.matcher(bullet.group(1));
        return lead.matches() ? lead.group(1) : "";
    }

    static boolean validLabel(String label) {
        return label != null && label.matches(ResumeProjectQuality.LABEL);
    }

    static void validate(Section section, List<Choice> choices) {
        if (section == null || choices == null || choices.isEmpty() || choices.size() > section.projects().size())
            throw invalid();
        Map<Integer, Project> projects = new HashMap<>();
        section.projects().forEach(project -> projects.put(project.line(), project));
        for (Choice choice : choices) {
            Project project = choice == null ? null : projects.remove(choice.line());
            if (project == null || choice.points() == null || choice.points().size() < 3 || choice.points().size() > 4
                    || choice.points().size() > project.bullets().size()) throw invalid();
            var allowed = new HashSet<>(project.bullets());
            var labels = new HashSet<String>();
            for (Point point : choice.points()) {
                if (point == null || !allowed.remove(point.line()) || !validLabel(point.label()) || !labels.add(point.label())) throw invalid();
            }
        }
    }

    static String apply(String source, String edited, Section section, List<Choice> choices) {
        if (section == null || choices == null) return edited;
        String[] original = BREAK.split(source, -1);
        String[] lines = BREAK.split(edited, -1);
        List<Choice> originalSelection = section.projects().stream().map(project -> new Choice(project.line(),
                project.bullets().stream().map(line -> new Point(line, sourceLabel(original[line - 1]))).toList())).toList();
        if (choices.equals(originalSelection) && choices.stream().flatMap(choice -> choice.points().stream())
                .allMatch(point -> BULLET.matcher(lines[point.line() - 1]).matches()
                        && point.label().equals(sourceLabel(lines[point.line() - 1])))) return edited;

        StringBuilder body = new StringBuilder();
        var breaks = BREAK.matcher(edited);
        for (int i = 0; i <= section.start(); i++) breaks.find();
        int bodyStart = breaks.end();
        String newline = breaks.group();
        int bodyEnd = edited.length();
        for (int i = section.start() + 1; i < section.end(); i++) {
            bodyEnd = breaks.find() ? breaks.start() : edited.length();
        }
        for (Choice choice : choices) {
            if (!body.isEmpty()) body.append(newline).append(newline);
            body.append(original[choice.line() - 1]);
            for (Point point : choice.points()) {
                int index = point.line() - 1;
                var bullet = BULLET.matcher(lines[index]);
                boolean marked = bullet.matches();
                if (marked && point.label().equals(sourceLabel(lines[index]))) {
                    body.append(newline).append(lines[index]);
                    continue;
                }
                String text = marked ? bullet.group(1) : lines[index].strip();
                String oldLabel = sourceLabel(original[index]);
                String prefix = point.label();
                var lead = LEAD.matcher(text);
                if (lead.matches() && (lead.group(1).equals(oldLabel) || lead.group(1).equals(prefix))) text = lead.group(2);
                body.append(newline).append("• ");
                if (!prefix.isEmpty()) body.append(prefix).append('：');
                body.append(text);
            }
        }
        return edited.substring(0, bodyStart) + body + edited.substring(bodyEnd);
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请至少保留一个项目，每个项目选择 3–4 条独立要点，每条填写不同的四字能力标签；不足时先补充实际材料");
    }
}
