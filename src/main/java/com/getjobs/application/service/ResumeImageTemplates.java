package com.getjobs.application.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** Reusable print layouts distilled from the five user-supplied reference images. */
final class ResumeImageTemplates {
    private static final List<String> IDS = List.of("reference-36", "reference-37", "reference-38", "reference-39", "reference-40");
    private static final String CSS = loadCss();
    private ResumeImageTemplates() {}

    static boolean supports(String id) { return IDS.contains(id); }
    static String css() { return CSS; }

    static void validatePhoto(String photo) {
        if (photo.length() > 1_000_000 || !photo.matches("data:image/(?:jpeg|png);base64,[A-Za-z0-9+/=]+")) {
            throw invalidPhoto();
        }
        try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(photo.substring(photo.indexOf(',') + 1))))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw invalidPhoto();
            var reader = readers.next();
            try {
                reader.setInput(input);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 4096 || height > 4096 || (long) width * height > 4_000_000) throw invalidPhoto();
            } finally { reader.dispose(); }
        } catch (IOException | IllegalArgumentException error) { throw invalidPhoto(); }
    }

    private static ResponseStatusException invalidPhoto() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "照片无效，请重新选择 JPG 或 PNG 图片");
    }

    static String banner(String id) {
        if (!id.equals("reference-37")) return "";
        return """
                <div class=image-resume-banner><span>个人简历</span><div class=banner-symbols aria-hidden=true>
                <svg viewBox="0 0 24 24"><path d="m3 9 9-5 9 5-9 5zM6 11v6q6 4 12 0v-6M21 10v7"/></svg>
                <svg viewBox="0 0 24 24"><path d="M4 8h16v12H4zM8 8V4h8v4M4 12h16M10 11v4h4v-4"/></svg>
                <svg viewBox="0 0 24 24"><path d="M7 3h10v15H7zM10 21h4M10 6v8M14 6v8"/></svg>
                </div></div>
                """;
    }

    static String heading(String text, String id, String cssClass) {
        String kind = cssClass;
        if (kind == null) kind = text.matches(".*(?:技能|证书|Skills|SKILLS).*") ? "section-skills"
                : text.matches(".*(?:评价|简介|Profile|SUMMARY).*") ? "section-profile" : "section-other";
        String label = escape(text);
        if (id.equals("reference-37")) label = "<span class=section-label>" + label + "</span>"
                + "<svg class=ribbon-tail viewBox=\"0 0 28 22\" aria-hidden=true><path d=\"M0 0H10L28 22H0Z\" fill=\"#215b78\"/><path d=\"M2 1L20 21M7 1L25 21\" stroke=\"white\" stroke-width=\"1\"/></svg>";
        String english = kind.equals("education-section-title") ? "Education" : kind.equals("section-skills") ? "Skills"
                : kind.equals("section-profile") ? "About" : text.contains("项目") ? "Projects" : text.matches(".*(?:校园|在校).*") ? "Campus" : "Experience";
        return "<h2 class=" + kind + (id.equals("reference-40") ? " data-en=\"" + english + "\"" : "") + ">" + label + "</h2>";
    }

    static String header(String header, String id) {
        if (!List.of("reference-37", "reference-40").contains(id)) return header;
        var output = new StringBuilder("<div class=header-details>");
        var matcher = java.util.regex.Pattern.compile("(<p>)(.*?)(</p>)", java.util.regex.Pattern.DOTALL).matcher(header);
        int previous = 0;
        while (matcher.find()) {
            output.append(header, previous, matcher.start());
            for (String field : matcher.group(2).split("\\s*[|｜]\\s*")) output.append("<p>").append(contactIcon(field, id)).append(field).append("</p>");
            previous = matcher.end();
        }
        return output.append(header, previous, header.length()).append("</div>").toString();
    }

    private static String contactIcon(String text, String id) {
        if (!id.equals("reference-40")) return "";
        String path = text.startsWith("电话") ? "M7 4 4 6q1 10 13 14l3-3-5-4-2 2q-4-2-5-5l2-2z"
                : text.startsWith("邮箱") ? "M3 5h18v14H3zM3 6l9 7 9-7"
                : text.startsWith("所在城市") ? "M12 21s7-8 7-12a7 7 0 0 0-14 0c0 4 7 12 7 12zM12 6v6M9 9h6" : "";
        return path.isEmpty() ? "" : "<svg class=contact-icon viewBox=\"0 0 24 24\" aria-hidden=true><path d=\"" + path + "\"/></svg>";
    }

    static String entry(String text, boolean education) {
        String[] fields = text.strip().split("\\s*[|｜]\\s*");
        String date = "";
        var values = new ArrayList<String>();
        for (String field : fields) {
            if (date.isEmpty() && field.matches("^(?:(?:19|20)\\d{2}).*") && field.length() < 55) date = field;
            else values.add(field);
        }
        if (values.isEmpty()) return "<h3>" + escape(text) + "</h3>";
        String role = String.join(" · ", values.subList(1, values.size()));
        return "<h3 class=\"" + (education ? "education-school" : "experience-entry") + " entry-grid\">"
                + "<span class=entry-org>" + escape(values.getFirst()) + "</span>"
                + "<span class=entry-role>" + escape(role) + "</span>"
                + (date.isEmpty() ? "" : "<span class=entry-date>" + escape(date) + "</span>") + "</h3>";
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String loadCss() {
        try (var input = ResumeImageTemplates.class.getResourceAsStream("/resume-image-templates.css")) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException error) { throw new IllegalStateException("无法载入图片参考模板", error); }
    }
}
