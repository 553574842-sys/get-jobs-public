package com.getjobs.application.service;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ResumeReferenceWord {
    private static final String WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String DOCUMENT = "word/document.xml";
    private static final String STYLES = "word/styles.xml";

    private ResumeReferenceWord() {}

    static ResumeReferenceAnalysis.Document read(byte[] bytes) throws Exception {
        var parts = ResumeFileService.wordParts(bytes, Set.of(DOCUMENT, STYLES));
        if (!parts.containsKey(DOCUMENT)) throw ResumeReferenceAnalysis.bad("没有找到 DOCX 正文");
        var document = parse(parts.get(DOCUMENT));
        var styleDocument = parts.containsKey(STYLES) ? parse(parts.get(STYLES)) : null;
        Map<String, Element> named = new HashMap<>();
        var defaults = child(child(element(styleDocument), "docDefaults"), "rPrDefault");
        var styleNodes = styleDocument == null ? null : styleDocument.getElementsByTagNameNS(WORD, "style");
        for (int i = 0; styleNodes != null && i < styleNodes.getLength(); i++) {
            var style = (Element) styleNodes.item(i);
            named.put(attr(style, "styleId"), style);
        }
        var paragraphs = document.getElementsByTagNameNS(WORD, "p");
        List<ResumeReferenceAnalysis.Line> lines = new ArrayList<>();
        for (int p = 0; p < paragraphs.getLength() && lines.size() < 900; p++) {
            var paragraph = (Element) paragraphs.item(p);
            var properties = child(paragraph, "pPr");
            String paragraphStyle = attr(child(properties, "pStyle"), "val");
            if (paragraphStyle == null) paragraphStyle = "Normal";
            StringBuilder text = new StringBuilder();
            LinkedHashSet<ResumeReferenceAnalysis.Style> styles = new LinkedHashSet<>();
            var runs = paragraph.getElementsByTagNameNS(WORD, "r");
            for (int i = 0; i < runs.getLength(); i++) {
                var run = (Element) runs.item(i);
                if (!belongsTo(run, paragraph)) continue;
                String value = runText(run);
                text.append(value);
                if (value.isBlank()) continue;
                List<Element> chain = new ArrayList<>();
                var direct = child(run, "rPr");
                chain.add(direct);
                addNamed(chain, named, attr(child(direct, "rStyle"), "val"));
                chain.add(child(properties, "rPr"));
                addNamed(chain, named, paragraphStyle);
                chain.add(child(defaults, "rPr"));
                styles.add(style(chain, value));
            }
            if (!text.toString().isBlank()) {
                boolean marked = paragraphStyle.matches("(?i)(?:heading|标题)[ _-]*[1-9]")
                        || child(properties, "outlineLvl") != null;
                lines.add(new ResumeReferenceAnalysis.Line(text.toString().strip(), null, List.copyOf(styles), marked));
            }
        }
        List<String> facts = new ArrayList<>();
        var section = (Element) document.getElementsByTagNameNS(WORD, "sectPr").item(0);
        var size = child(section, "pgSz");
        String width = mm(attr(size, "w")), height = mm(attr(size, "h"));
        if (width != null && height != null) facts.add("Word 声明页面尺寸 · " + width + " × " + height + " 毫米");
        var margins = child(section, "pgMar");
        String top = mm(attr(margins, "top")), bottom = mm(attr(margins, "bottom"));
        String left = mm(attr(margins, "left")), right = mm(attr(margins, "right"));
        if (top != null && bottom != null && left != null && right != null)
            facts.add("首节声明页边距 · 上 " + top + "、右 " + right + "、下 " + bottom + "、左 " + left + " 毫米");
        String cols = attr(child(section, "cols"), "num");
        if (cols != null && cols.matches("[1-9][0-9]?"))
            facts.add("首节声明分栏 · " + cols + " 栏");
        int tables = document.getElementsByTagNameNS(WORD, "tbl").getLength();
        if (tables > 0) facts.add("正文包含 " + tables + " 个表格，可用于横向对齐或分栏");
        int pictures = document.getElementsByTagNameNS("http://schemas.openxmlformats.org/drawingml/2006/picture", "pic").getLength();
        if (pictures > 0) facts.add("正文包含 " + pictures + " 个图片对象，需根据页面确认照片用途和位置");
        return new ResumeReferenceAnalysis.Document("DOCX", lines, List.of(), facts);
    }

    private static org.w3c.dom.Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    private static boolean belongsTo(Element node, Element paragraph) {
        for (Node parent = node.getParentNode(); parent != null; parent = parent.getParentNode()) {
            if (parent instanceof Element current && WORD.equals(current.getNamespaceURI()) && "p".equals(current.getLocalName()))
                return current == paragraph;
        }
        return false;
    }

    private static String runText(Element run) {
        StringBuilder result = new StringBuilder();
        for (Node node = run.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!WORD.equals(node.getNamespaceURI())) continue;
            if ("t".equals(node.getLocalName())) result.append(node.getTextContent());
            if ("tab".equals(node.getLocalName()) || "br".equals(node.getLocalName())) result.append(' ');
        }
        return result.toString();
    }

    private static ResumeReferenceAnalysis.Style style(List<Element> chain, String text) {
        String font = null, color = null;
        Double points = null;
        boolean eastAsian = text.codePoints().anyMatch(code -> Character.UnicodeScript.of(code) == Character.UnicodeScript.HAN);
        for (var properties : chain) {
            var fonts = child(properties, "rFonts");
            if (font == null) {
                font = attr(fonts, eastAsian ? "eastAsia" : "ascii");
                if (font == null && !eastAsian) font = attr(fonts, "hAnsi");
                if (font == null) {
                    String theme = attr(fonts, eastAsian ? "eastAsiaTheme" : "asciiTheme");
                    if (theme == null && !eastAsian) theme = attr(fonts, "hAnsiTheme");
                    if (theme != null) font = "主题字族（" + theme + "）";
                }
            }
            if (points == null) {
                String size = attr(child(properties, "sz"), "val");
                if (size != null && size.matches("[1-9][0-9]{0,3}")) points = Integer.parseInt(size) / 2.0;
            }
            if (color == null) {
                var declaration = child(properties, "color");
                String rgb = attr(declaration, "val");
                if (rgb != null && rgb.matches("(?i)[0-9a-f]{6}")) color = "#" + rgb.toUpperCase(java.util.Locale.ROOT);
                else if (declaration != null) color = "自动或主题颜色";
            }
        }
        return new ResumeReferenceAnalysis.Style(font, points, color);
    }

    private static void addNamed(List<Element> chain, Map<String, Element> named, String id) {
        Set<String> visited = new HashSet<>();
        while (id != null && visited.add(id)) {
            var style = named.get(id);
            if (style == null) break;
            chain.add(child(style, "rPr"));
            id = attr(child(style, "basedOn"), "val");
        }
    }

    private static Element element(org.w3c.dom.Document document) {
        return document == null ? null : document.getDocumentElement();
    }

    private static Element child(Element parent, String name) {
        for (Node node = parent == null ? null : parent.getFirstChild(); node != null; node = node.getNextSibling())
            if (node instanceof Element element && WORD.equals(node.getNamespaceURI()) && name.equals(node.getLocalName())) return element;
        return null;
    }

    private static String attr(Element node, String name) {
        if (node == null) return null;
        String value = node.getAttributeNS(WORD, name);
        return value.isBlank() ? null : value;
    }

    private static String mm(String value) {
        if (value == null || !value.matches("-?[0-9]{1,7}")) return null;
        return String.valueOf(Math.round(Integer.parseInt(value) * 25.4 / 1440));
    }
}
