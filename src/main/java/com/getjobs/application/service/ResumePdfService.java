package com.getjobs.application.service;

import com.microsoft.playwright.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.HashSet;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;

@Service
public class ResumePdfService {
    public record Preview(int totalPages, List<String> images, boolean truncated) {}
    public record Layout(String template, double fontSize, double lineHeight, String photo) {
        public Layout(String template, double fontSize, double lineHeight) { this(template, fontSize, lineHeight, null); }
        public Layout {
            if (template == null) template = "standard";
            if (ResumeTemplates.find(template) == null
                    || !Double.isFinite(fontSize) || fontSize < 10 || fontSize > 12
                    || !Double.isFinite(lineHeight) || lineHeight < 1.4 || lineHeight > 1.9)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有效的排版、10–12 pt 字号和 1.4–1.9 倍行距");
            if (photo != null) {
                if (photo.isBlank()) photo = null;
                else ResumeImageTemplates.validatePhoto(photo);
            }
        }
    }
    public static final Layout DEFAULT_LAYOUT = new Layout("standard", 10.5, 1.65);
    private static final Pattern EXPLICIT_SECTION = Pattern.compile("^#{1,2}\\s+.{1,50}$");
    private static final Pattern EXPLICIT_ENTRY = Pattern.compile("^#{3,6}\\s+.{1,160}$");
    private static final Pattern INLINE_DATE = Pattern.compile(".*(?:19|20)\\d{2}.*");
    private static final Pattern WORK_SECTION = Pattern.compile(
            "(?i)(?:工作(?:经历|经验)|实习(?:经历|经验)|任职经历|职业经历|工作[与及和／/、]实习(?:经历)?|professional experience|(?:relevant |work )?experience|work history|employment(?: history)?|internships?(?: experience)?|work and internship experience)[:：]?");
    private static final Pattern INTERNSHIP_SECTION = Pattern.compile(
            "(?i)(?:实习(?:经历|经验)(?:\\s+(?:(?:professional|internship)\\s+)?experience)?|internships?(?:\\s+experience)?)[:：]?");
    private static final Pattern DATE_LINE = Pattern.compile("(?i)^(?:(?:任职|工作|实习)?(?:时间|日期|期间)|dates?|period)\\s*[:：].+|^(?:起始 |截至 |所选时间段 )?(?:19|20)\\d{2}(?:[\\d\\s年月日./—–~～－-]|至今|现在|至|present|current|to)*$");
    private static final Pattern SENTENCE_END = Pattern.compile("(?i)(?<!\\b(?:inc|ltd|co|corp))\\.$|[。；;！？!?]$");
    private static final Pattern CLOSING_QUOTES = Pattern.compile("[\\p{Pe}\\p{Pf}\"']+$");
    private static final Pattern ADDITIONAL_LIST_MARKER = Pattern.compile("^(?:[–—◦○■□]|\\d{1,2}[.)、]|[（(][一二三四五六七八九十\\d]+[）)])");
    private static final Pattern FIELD_SEPARATOR = Pattern.compile("[|｜]");
    private static final String EDUCATION_ENGLISH = "(?:education(?:\\s+(?:and|&)\\s+research)?|academic\\s+(?:background|qualifications))";
    private static final Pattern EDUCATION_SECTION = Pattern.compile(
            "(?i)(?:(?:教育(?:经历|背景|与研究|与科研)?|学历(?:背景)?|学术背景)(?:\\s+(?:[|｜/]\\s*)?"
                    + EDUCATION_ENGLISH + ")?|" + EDUCATION_ENGLISH + ")[:：]?");
    private static final Pattern SCHOOL_NAME = Pattern.compile(
            "(?iu)\\p{IsHan}(?:大学|学院|学校|中学|学堂|研究生院|研究院|研究所)(?=$|[\\s|｜（(])"
                    + "|\\b(?:university|universit[éäà]|universidad|universiteit|college|polytechnic|academy|school|hochschule|institut(?:e)?)\\b");
    private static final Pattern DEGREE = Pattern.compile(
            "(?i)本科|大专|专科|学士|硕士|博士|研究生|\\b(?:b\\.?a|b\\.?sc|beng|m\\.?a|m\\.?sc|meng|m\\.?s|mba|ph\\.?d|bachelor|master|doctorate)\\b");
    private static final Pattern EDUCATION_DETAIL = Pattern.compile(
            "(?i)^(?:研究(?:方向|主题|课题|兴趣|领域)|(?:相关|主要|核心|主修|选修)?课程|毕业论文|学位论文|论文|导师|绩点|成绩|荣誉"
                    + "|(?:research(?:\\s+(?:focus|interests?|areas?|topics?))?|(?:relevant\\s+)?coursework|thesis|dissertation|"
                    + "supervisor|advisor|gpa|grades?|major|degree|honou?rs?)(?=[:：\\s]|$))");

    private enum LineStyle {
        EXPERIENCE_SECTION("h2", "experience-section-title"),
        EXPERIENCE_ENTRY("h3", "experience-entry"),
        EXPERIENCE_PROJECT("h4", "experience-project"),
        EDUCATION_SECTION("h2", "education-section-title"),
        SCHOOL("h3", "education-school"),
        EDUCATION_DETAIL("p", "education-detail");

        private final String tag;
        private final String cssClass;
        LineStyle(String tag, String cssClass) { this.tag = tag; this.cssClass = cssClass; }

        boolean education() {
            return this == EDUCATION_SECTION || this == SCHOOL || this == EDUCATION_DETAIL;
        }
    }
    private static final String REFERENCE_CSS = resourceCss("/resume-reference.css");
    private static final String COMPACT_BLUE_CSS = resourceCss("/resume-compact-blue-print.css");
    // ponytail: one local export at a time; use a bounded renderer pool if shared hosting is needed.
    private final Semaphore exporting = new Semaphore(1);

    public byte[] render(String title, String content) {
        return render(title, content, DEFAULT_LAYOUT);
    }

    public byte[] render(String title, String content, Layout layout) {
        return render(title, content, layout, false);
    }

    public byte[] renderExperience(String title, String content) {
        ResumeProjectQuality.requireReady(content);
        return render(title, content, new Layout("reference-01", 10.5, 1.6), true);
    }

    private byte[] render(String title, String content, Layout layout, boolean formatDraftLists) {
        if (layout == null) layout = DEFAULT_LAYOUT;
        if (!exporting.tryAcquire()) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "正在导出另一份简历，请稍后重试");
        try (Playwright playwright = Playwright.create(new Playwright.CreateOptions()
                .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")))) {
            BrowserType.LaunchOptions options = new BrowserType.LaunchOptions().setHeadless(true).setTimeout(30_000);
            String bundled = System.getProperty("getjobs.browser.executable");
            if (bundled != null && !bundled.isBlank()) {
                if (!Files.isRegularFile(Path.of(bundled))) throw new IllegalStateException("内置浏览器缺失");
                options.setExecutablePath(Path.of(bundled));
            } else if (System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows")) {
                options.setChannel("msedge");
            }
            try (Browser browser = playwright.chromium().launch(options)) {
                Page page = browser.newPage();
                page.setDefaultTimeout(30_000);
                page.route("**/*", Route::abort);
                page.setContent(html(title, content, layout, formatDraftLists));
                page.evaluate("() => document.fonts.ready");
                return page.pdf(new Page.PdfOptions().setFormat("A4").setPrintBackground(true).setPreferCSSPageSize(true));
            }
        } catch (PlaywrightException | IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "PDF 导出失败，请确认内置浏览器可用；Windows 开发环境需安装 Microsoft Edge");
        } finally {
            exporting.release();
        }
    }

    public int pageCount(byte[] pdf) {
        try (var document = Loader.loadPDF(pdf)) { return document.getNumberOfPages(); }
        catch (IOException e) { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "无法读取 PDF 页数，请重新生成"); }
    }

    public Preview preview(String title, String content) {
        return preview(title, content, DEFAULT_LAYOUT);
    }

    public Preview preview(String title, String content, Layout layout) {
        return previewBytes(render(title, content, layout, false));
    }

    public Preview previewBytes(byte[] pdf) {
        try (var document = Loader.loadPDF(pdf)) {
            int count = document.getNumberOfPages();
            PDFRenderer renderer = new PDFRenderer(document);
            List<String> images = new ArrayList<>();
            // ponytail: bound preview memory; the complete vector PDF remains available for download.
            for (int page = 0; page < Math.min(count, 8); page++) {
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                ImageIO.write(renderer.renderImageWithDPI(page, 120), "png", png);
                images.add("data:image/png;base64," + Base64.getEncoder().encodeToString(png.toByteArray()));
            }
            return new Preview(count, images, count > images.size());
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "无法生成 PDF 分页预览，请重试");
        }
    }

    static String html(String title, String content) {
        return html(title, content, DEFAULT_LAYOUT);
    }

    static String html(String title, String content, Layout layout) {
        return html(title, content, layout, false);
    }

    static String html(String title, String content, Layout layout, boolean formatDraftLists) {
        return html(title, content, layout, formatDraftLists, null);
    }

    public String webPage(String title, String content, Layout layout, String workbenchUrl, String pdfUrl) {
        String actions = "<nav class=\"resume-actions\" aria-label=\"简历操作\"><a href=\"" + escape(workbenchUrl)
                + "\">返回工作台</a><a class=\"resume-download\" href=\"" + escape(pdfUrl) + "\">下载 PDF</a></nav>";
        return html(title, content, layout, false, actions);
    }

    private static String html(String title, String content, Layout layout, boolean formatDraftLists, String webActions) {
        if (layout == null) layout = DEFAULT_LAYOUT;
        var template = ResumeTemplates.find(layout.template());
        boolean reference = template.reference() || layout.photo() != null;
        boolean imageTemplate = ResumeImageTemplates.supports(template.id());
        boolean web = webActions != null;
        boolean explicitHeadings = reference || web;
        StringBuilder body = new StringBuilder();
        StringBuilder header = new StringBuilder();
        boolean sectionOpen = false;
        boolean arrangedExperiences = false;
        int headerLines = 0;
        var section = ResumeProjectPlan.find(content);
        var projectTitles = new HashSet<Integer>();
        var projectPoints = new HashSet<Integer>();
        for (var project : ResumeProjectQuality.inspect(content).projects()) {
            if (project.bullets().isEmpty()) continue;
            projectTitles.add(project.line());
            projectPoints.addAll(project.bullets());
        }
        String[] lines = content.split("\\r\\n|\\r|\\n", -1);
        LineStyle[] styles = lineStyles(lines, projectTitles);
        boolean first = true;
        boolean experienceSection = false;
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            LineStyle style = styles[index];
            int number = index + 1;
            String heading = ResumeProjectPlan.headingText(line);
            boolean explicitEntry = EXPLICIT_ENTRY.matcher(line.strip()).matches();
            boolean existingEntry = projectTitles.contains(number) || (explicitHeadings || arrangedExperiences) && explicitEntry;
            boolean internshipHeading = INTERNSHIP_SECTION.matcher(heading).matches();
            String tag = first && !line.isBlank() ? "h1" : style != null ? style.tag :
                    (internshipHeading || isHeading(heading) || ResumeProjectQuality.projectSection(heading)
                            || explicitHeadings && EXPLICIT_SECTION.matcher(line.strip()).matches()
                            || web && isBilingualHeading(heading)) ? "h2"
                    : existingEntry ? "h3" : "p";
            if (tag.equals("h2") || EXPLICIT_SECTION.matcher(line.strip()).matches()) arrangedExperiences = heading.equals("工作与实习经历");
            if (!line.isBlank()) first = false;
            if (reference && tag.equals("h2")) {
                if (sectionOpen) body.append("</section>");
                body.append("<section class=resume-section>");
                sectionOpen = true;
            }
            if (reference && !sectionOpen && (tag.equals("h1")
                    || body.isEmpty() && !line.isBlank() && line.length() <= 85 && headerLines < 3
                    && !ResumeProjectPlan.BULLET.matcher(line).matches())) {
                var simulationName = java.util.regex.Pattern.compile("^(.+?)[（(]([^（）()]*?(?:模拟|合成|虚构)[^（）()]*)[）)]$").matcher(heading);
                if (tag.equals("h1") && simulationName.matches()) {
                    header.append("<h1>").append(escape(simulationName.group(1).strip())).append("</h1>")
                            .append("<p class=simulation-note style=\"font-size:10pt;font-weight:400;line-height:1.5\">（")
                            .append(escape(simulationName.group(2))).append("）</p>");
                } else header.append('<').append(tag).append('>').append(escape(line)).append("</").append(tag).append('>');
                if (!tag.equals("h1")) headerLines++;
                continue;
            }
            if (reference && !sectionOpen && line.isBlank() && body.isEmpty()) continue;
            if (tag.equals("h2") || isBilingualHeading(heading) || EXPLICIT_SECTION.matcher(line.strip()).matches())
                experienceSection = style == LineStyle.EXPERIENCE_SECTION;
            boolean educationDetail = style == LineStyle.EDUCATION_DETAIL;
            if (tag.equals("p") && (experienceSection || educationDetail) && !isExperienceMetadata(line.strip())) {
                // Reflow only the display text, keeping the source and original line numbers intact.
                LineStyle continuationStyle = educationDetail ? LineStyle.EDUCATION_DETAIL : null;
                while (index + 1 < lines.length && styles[index + 1] == continuationStyle
                        && isExtractedContinuation(lines[index], lines[index + 1], educationDetail)) {
                    line = joinBodyLines(line, lines[++index]);
                }
            }
            boolean education = style != null && style.education();
            if (!education && (web || imageTemplate || formatDraftLists || projectPoints.contains(number))) {
                var bullet = ResumeProjectPlan.BULLET.matcher(line);
                if (bullet.matches()) {
                    if (web) {
                        body.append("<p class=project-point>• ").append(webInline(bullet.group(1))).append("</p>");
                        continue;
                    }
                    var lead = ResumeProjectPlan.LEAD.matcher(bullet.group(1).replace("**", "").replace("__", ""));
                    body.append(template.id().equals("reference-40") ? "<p class=project-point>" : "<p class=project-point>• ");
                    if (lead.matches()) body.append("<strong>").append(escape(lead.group(1))).append("</strong> ")
                            .append(escape(lead.group(2)));
                    else body.append(escape(bullet.group(1)));
                    body.append("</p>");
                    continue;
                }
            }
            if (line.isBlank() && section != null && number > section.start() + 1 && number <= section.end()) continue;
            boolean inferredTitle = style != null && style != LineStyle.EXPERIENCE_SECTION && !explicitEntry && !existingEntry;
            boolean showHeading = education ? explicitEntry || EXPLICIT_SECTION.matcher(line.strip()).matches()
                    : !inferredTitle && (tag.equals("h2") || tag.equals("h3") || tag.equals("h4")) || web && tag.equals("h1");
            String text = showHeading ? ResumeProjectPlan.headingText(line) : line;
            if (imageTemplate && tag.equals("h2")) {
                body.append(ResumeImageTemplates.heading(text, template.id(), style == null ? null : style.cssClass));
                continue;
            }
            if (imageTemplate && tag.equals("h3") && FIELD_SEPARATOR.matcher(text).find()) {
                body.append(ResumeImageTemplates.entry(text, education));
                continue;
            }
            if (!education && reference && sectionOpen && tag.equals("p") && !ResumeProjectPlan.BULLET.matcher(line).matches()) {
                String[] parts = text.strip().split("\\s+[|｜]\\s+");
                if (parts.length >= 2 && INLINE_DATE.matcher(parts[parts.length - 1]).matches()) tag = "h3";
            }
            if (!education && tag.equals("h3") && !web && (!inferredTitle || reference && INLINE_DATE.matcher(text).matches())) {
                String[] parts = text.split("\\s+[|｜]\\s+", 2);
                if (parts.length == 2 && !parts[1].isBlank()) {
                    body.append(style == LineStyle.EXPERIENCE_ENTRY ? "<h3 class=\"project-header experience-entry\"><span>" : "<h3 class=project-header><span>")
                            .append(escape(parts[0]))
                            .append("</span><span class=project-meta>").append(escape(parts[1])).append("</span></h3>");
                    continue;
                }
            }
            if (text.isEmpty()) text = " ";
            body.append('<').append(tag);
            if (style != null && !tag.equals("h1")) body.append(" class=").append(style.cssClass);
            body.append('>').append(web ? webInline(text) : escape(text))
                    .append("</").append(tag).append('>');
        }
        if (sectionOpen) body.append("</section>");
        String page = reference
                ? "<div class=\"resume-document " + template.layout() + " header-" + template.header()
                  + " heading-" + template.heading() + (imageTemplate ? " image-template " + template.id() : "")
                  + "\" style=\"--accent:" + template.accent() + ";--banner:"
                  + template.banner() + "\">" + ResumeImageTemplates.banner(template.id())
                  + "<header class=\"resume-header" + (layout.photo() == null ? "" : " has-photo") + "\">"
                  + ResumeImageTemplates.header(header.toString(), template.id()) + (layout.photo() == null ? "" : "<img class=resume-photo alt=\"证件照\" src=\"" + layout.photo() + "\">")
                  + "</header><main class=resume-content>" + body + "</main></div>"
                : body.toString();
        if (web) page = webActions + "<article class=\"web-resume\">" + page + "</article>";
        return """
                <!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
                <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src data:">
                """ + (web ? """
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <meta name="robots" content="noindex, nofollow">
                """ : "") + "<title>" + escape(title) + """
                </title><style>
                @page { size:A4; margin:18mm 18mm; }
                body { margin:0; color:#303941; font-family:Arial,'Microsoft YaHei','PingFang SC','Noto Sans CJK SC',sans-serif; font-size:10.5pt; line-height:1.65; }
                h1 { margin:0 0 11pt; color:#15242d; font-size:27pt; font-weight:700; line-height:1.2; break-after:avoid; }
                h2 { display:flex; align-items:center; gap:10pt; margin:16pt 0 6pt; color:#15242d; font-size:15pt; font-weight:700; line-height:1.25; break-after:avoid; }
                h2::after { content:''; flex:1 0 12pt; border-top:.55pt solid #aebdc1; }
                h3 { margin:8pt 0 2pt; color:#202b34; font-size:calc(1em + 1.4pt); font-weight:700; line-height:1.35; break-after:avoid; }
                h2 + h3 { margin-top:0; }
                p { margin:0 0 3pt; orphans:2; widows:2; }
                .project-point { margin-left:13pt; text-indent:-9pt; }
                h3 + .project-point { break-inside:avoid; }
                .project-point strong { margin-right:.3em; color:#215c5d; font-size:.97em; font-weight:700; }
                .project-header { display:flex; justify-content:space-between; align-items:baseline; gap:12pt; }
                .project-meta { font-size:9.3pt; font-weight:400; color:#53646a; text-align:right; max-width:40%; }
                h1,h2,h3,p { white-space:pre-wrap; overflow-wrap:anywhere; }
                """ + layoutCss(layout) + (reference ? REFERENCE_CSS : "") + SECTION_CSS + (web ? WEB_CSS : "")
                + (template.id().equals("reference-39") ? COMPACT_BLUE_CSS : "")
                + (imageTemplate ? ResumeImageTemplates.css() : "")
                + "</style></head><body>" + page + "</body></html>";
    }

    private static LineStyle[] lineStyles(String[] lines, HashSet<Integer> projectTitles) {
        var styles = new LineStyle[lines.length];
        boolean work = false;
        boolean projects = false;
        boolean education = false;
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index].strip();
            String heading = ResumeProjectPlan.headingText(line);
            var bilingual = BILINGUAL_HEADING.matcher(heading);
            String label = bilingual.matches() ? bilingual.group(1) : heading;
            boolean workHeading = WORK_SECTION.matcher(heading).matches() || WORK_SECTION.matcher(label).matches()
                    || INTERNSHIP_SECTION.matcher(heading).matches();
            boolean projectHeading = ResumeProjectQuality.projectSection(heading);
            boolean educationHeading = EDUCATION_SECTION.matcher(heading).matches();
            if (workHeading || projectHeading || educationHeading || isHeading(heading) || isBilingualHeading(heading)
                    || EXPLICIT_SECTION.matcher(line).matches()) {
                work = workHeading;
                projects = projectHeading;
                education = educationHeading;
                if (education) styles[index] = LineStyle.EDUCATION_SECTION;
                else if (work || projects) styles[index] = LineStyle.EXPERIENCE_SECTION;
                continue;
            }
            if (education) {
                if (!line.isBlank()) styles[index] = isSchoolLine(line, heading) ? LineStyle.SCHOOL : LineStyle.EDUCATION_DETAIL;
                continue;
            }
            if ((!work && !projects) || line.isBlank() || ResumeProjectPlan.BULLET.matcher(line).matches()) continue;
            if (EXPLICIT_ENTRY.matcher(line).matches()) {
                styles[index] = work && line.startsWith("####") ? LineStyle.EXPERIENCE_PROJECT : LineStyle.EXPERIENCE_ENTRY;
                continue;
            }
            if (projects && projectTitles.contains(index + 1)) {
                styles[index] = LineStyle.EXPERIENCE_ENTRY;
                continue;
            }
            if (!isExperienceLabel(line)) continue;
            int next = nextExperienceContentLine(lines, index + 1);
            if (next == lines.length) continue;
            boolean followedByBullet = ResumeProjectPlan.BULLET.matcher(lines[next]).matches();
            int previousContent = index - 1;
            while (previousContent >= 0 && isExperienceMetadata(lines[previousContent].strip())) previousContent--;
            if (work && previousContent >= 0 && styles[previousContent] == LineStyle.EXPERIENCE_ENTRY && followedByBullet) {
                styles[index] = LineStyle.EXPERIENCE_PROJECT;
                continue;
            }
            String previous = index == 0 ? "" : lines[index - 1].strip();
            boolean boundary = previous.isBlank() || SENTENCE_END.matcher(previous).find()
                    || index > 0 && styles[index - 1] == LineStyle.EXPERIENCE_SECTION;
            boolean titled = FIELD_SEPARATOR.matcher(line).find() || INLINE_DATE.matcher(line).matches();
            if (followedByBullet && (boundary || titled)) {
                styles[index] = LineStyle.EXPERIENCE_ENTRY;
            } else if (work && (boundary || titled) && isExperienceLabel(lines[next].strip())) {
                int after = nextExperienceContentLine(lines, next + 1);
                if (after < lines.length && ResumeProjectPlan.BULLET.matcher(lines[after]).matches())
                    styles[index] = LineStyle.EXPERIENCE_ENTRY;
            }
        }
        return styles;
    }

    private static boolean isSchoolLine(String line, String heading) {
        if (EDUCATION_DETAIL.matcher(heading).find() || ResumeProjectPlan.BULLET.matcher(line).matches()) return false;
        if (EXPLICIT_ENTRY.matcher(line).matches()) return true;
        if (line.length() > 160) return false;
        boolean separated = FIELD_SEPARATOR.matcher(heading).find();
        String firstField = FIELD_SEPARATOR.split(heading, 2)[0];
        if (SCHOOL_NAME.matcher(firstField).find() && (separated || !SENTENCE_END.matcher(line).find())) return true;
        var degree = DEGREE.matcher(heading);
        return degree.find() && degree.start() > 0
                && (separated || INLINE_DATE.matcher(heading).matches() && !SENTENCE_END.matcher(line).find());
    }

    private static boolean isExperienceLabel(String line) {
        return !isExperienceMetadata(line) && line.length() <= 160 && !line.startsWith("#")
                && !isHeading(line) && !isBilingualHeading(line)
                && !SENTENCE_END.matcher(line).find() && !ResumeProjectPlan.BULLET.matcher(line).matches();
    }

    private static boolean isExperienceMetadata(String line) {
        return line.isBlank() || line.equals("生成参考") || DATE_LINE.matcher(line).matches();
    }

    private static int nextExperienceContentLine(String[] lines, int index) {
        while (index < lines.length && isExperienceMetadata(lines[index].strip())) index++;
        return index;
    }

    private static boolean isExtractedContinuation(String before, String after, boolean educationDetail) {
        String next = after.strip();
        if (next.isEmpty() || next.startsWith("#") || next.startsWith(">") || after.startsWith("　　") || isListItem(after)
                || educationDetail && EDUCATION_DETAIL.matcher(next).find()
                || ResumeProjectPlan.LEAD.matcher(next).matches() || isExperienceMetadata(next)
                || isHeading(next) || isBilingualHeading(next) || INTERNSHIP_SECTION.matcher(next).matches()) return false;
        if (before.endsWith("  ") || before.endsWith("\\")) return false;
        String text = CLOSING_QUOTES.matcher(before.stripTrailing()).replaceFirst("");
        if (SENTENCE_END.matcher(text).find() || text.endsWith("…")) return false;
        return text.endsWith("，") || text.endsWith("、") || text.endsWith(",")
                || text.codePoints().map(character -> character < 0x100 ? 1 : 2).sum() >= 72;
    }

    private static boolean isListItem(String line) {
        return ResumeProjectPlan.BULLET.matcher(line).matches() || ADDITIONAL_LIST_MARKER.matcher(line.stripLeading()).find();
    }

    private static String joinBodyLines(String before, String after) {
        String left = before.stripTrailing();
        String right = after.stripLeading();
        int leftEdge = left.codePointBefore(left.length());
        boolean space = latinWordCharacter(right.codePointAt(0))
                && (latinWordCharacter(leftEdge) || ",)]".indexOf(leftEdge) >= 0);
        return left + (space ? " " : "") + right;
    }

    private static boolean latinWordCharacter(int codePoint) {
        return Character.isDigit(codePoint) || Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN;
    }

    private static final Pattern WEB_INLINE = Pattern.compile("\\*\\*([^*]+)\\*\\*|\\[([^\\]]+)\\]\\((https?://[^\\s)]+)\\)");
    private static final Pattern BILINGUAL_HEADING = Pattern.compile("^(.+?)\\s+[A-Z][A-Z &/]+$");
    private static final String SECTION_CSS = """
            h2.experience-section-title, h2.education-section-title { font-size:14pt; font-weight:700; }
            h3.experience-entry, h3.education-school { font-size:calc(1em + 1.3pt); font-weight:700; }
            p.education-detail { font-size:1em; font-weight:400; }
            h4.experience-project { margin:0 0 4pt; font-size:1em; font-weight:700;
                                   line-height:1.4; white-space:pre-wrap; overflow-wrap:anywhere; break-after:avoid; }
            """;
    private static final String WEB_CSS = """
            .resume-actions { display:flex; justify-content:space-between; align-items:center; gap:1rem; max-width:52rem;
                              margin:0 auto; padding:1rem clamp(1rem,5vw,3rem); font-size:.875rem; box-sizing:border-box; }
            .resume-actions a { color:#334155; text-decoration:none; font-weight:600; }
            .resume-actions a:hover { text-decoration:underline; }
            .resume-actions .resume-download { padding:.45rem .8rem; border:1px solid #cbd5e1; border-radius:.45rem; background:white; }
            .web-resume { box-sizing:border-box; max-width:52rem; margin:0 auto 2rem; padding:clamp(1rem,5vw,3rem);
                          background:white; border:1px solid #e2e8f0; border-radius:.8rem; }
            .web-resume h1 { font-size:clamp(1.7rem,4.5vw,2.3rem); }
            .web-resume a { color:#155d76; text-underline-offset:.15em; }
            .web-resume .project-point { margin-bottom:.35rem; }
            @media screen { body { background:#f4f6f8; } }
            @media (max-width:52rem) { .web-resume { border-inline:0; border-radius:0; margin-bottom:0; } }
            @media print {
                .resume-actions { display:none; }
                .web-resume { padding:0; border:0; margin:0; }
            }
            """;

    private static boolean isBilingualHeading(String heading) {
        var match = BILINGUAL_HEADING.matcher(heading);
        return match.matches() && isHeading(match.group(1));
    }

    private static String webInline(String text) {
        var matches = WEB_INLINE.matcher(text);
        var result = new StringBuilder();
        int end = 0;
        while (matches.find()) {
            result.append(escape(text.substring(end, matches.start())));
            if (matches.group(1) != null) {
                result.append("<strong>").append(escape(matches.group(1))).append("</strong>");
            } else {
                result.append("<a href=\"").append(escape(matches.group(3))).append("\" rel=\"noreferrer\">")
                        .append(escape(matches.group(2))).append("</a>");
            }
            end = matches.end();
        }
        return result.append(escape(text.substring(end))).toString();
    }

    private static String resourceCss(String resourcePath) {
        try (var resource = ResumePdfService.class.getResourceAsStream(resourcePath)) {
            return new String(resource.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new IllegalStateException("无法载入简历版式", error);
        }
    }

    private static String layoutCss(Layout layout) {
        String variant = switch (layout.template()) {
            case "clear" -> "h1{font-size:29pt}h2{margin:19pt 0 8pt}h2::after{border-top-color:#82989c}h3{margin-top:10pt}h2+h3{margin-top:0}p{margin-bottom:4pt}";
            case "compact" -> "@page{margin:14mm 16mm}h1{font-size:23pt;margin-bottom:7pt}h2{margin:10pt 0 4pt;font-size:14pt}h3{margin-top:5pt}h2+h3{margin-top:0}p{margin-bottom:1pt}";
            case "reference-07" -> "@page{margin:15mm}";
            case "reference-36", "reference-38", "reference-39" -> "@page{margin:13mm 15mm}";
            case "reference-37", "reference-40" -> "@page{margin:12mm 14mm}";
            default -> "";
        };
        return "body{font-size:" + layout.fontSize() + "pt;line-height:" + layout.lineHeight() + "}" + variant;
    }

    static boolean isHeading(String line) {
        String heading = line.strip();
        return EDUCATION_SECTION.matcher(heading).matches()
                || heading.matches("(?i)(个人简介|个人优势|职业概述|求职意向|工作经历|实习经历|实践经历|工作与实习经历|项目经历|个人项目|项目经验|项目实践|校园经历|在校经历|技能|专业技能|个人技能|技能特长|技能证书|技能清单|技能与语言|技能[与&]爱好|荣誉奖项|证书|自我评价|summary|profile|experience|work experience|projects|personal projects|skills|languages|certifications)[:：]?");
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
}
