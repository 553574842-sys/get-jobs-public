package com.getjobs.application.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColorN;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColorSpace;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceCMYKColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceGrayColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceRGBColor;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingColor;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingColorN;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingColorSpace;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingDeviceCMYKColor;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingDeviceGrayColor;
import org.apache.pdfbox.contentstream.operator.color.SetStrokingDeviceRGBColor;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

final class ResumeReferencePdf extends PDFTextStripper {
    private record TextRun(ResumeReferenceAnalysis.Line line, float start, float end) {}

    private final List<ResumeReferenceAnalysis.Line> lines = new ArrayList<>();
    private final List<TextRun> pageRuns = new ArrayList<>();
    private final IdentityHashMap<TextPosition, String> colors = new IdentityHashMap<>();
    private final LinkedHashSet<ResumeReferenceAnalysis.Style> styles = new LinkedHashSet<>();
    private final StringBuilder line = new StringBuilder();
    private float startX = Float.NaN;
    private float endX = Float.NaN;

    private ResumeReferencePdf() {
        setSortByPosition(true);
        addOperator(new SetNonStrokingColor(this));
        addOperator(new SetNonStrokingColorN(this));
        addOperator(new SetNonStrokingColorSpace(this));
        addOperator(new SetNonStrokingDeviceCMYKColor(this));
        addOperator(new SetNonStrokingDeviceGrayColor(this));
        addOperator(new SetNonStrokingDeviceRGBColor(this));
        addOperator(new SetStrokingColor(this));
        addOperator(new SetStrokingColorN(this));
        addOperator(new SetStrokingColorSpace(this));
        addOperator(new SetStrokingDeviceCMYKColor(this));
        addOperator(new SetStrokingDeviceGrayColor(this));
        addOperator(new SetStrokingDeviceRGBColor(this));
    }

    static ResumeReferenceAnalysis.Document read(byte[] bytes) throws IOException {
        try (var pdf = Loader.loadPDF(bytes)) {
            if (pdf.getNumberOfPages() > ResumeReferenceAnalysis.MAX_PAGES)
                throw ResumeReferenceAnalysis.bad("请选择 6 页以内的参考 PDF");
            if (!pdf.getCurrentAccessPermission().canExtractContent())
                throw ResumeReferenceAnalysis.bad("请选择允许读取内容的 PDF");
            var reader = new ResumeReferencePdf();
            reader.writeText(pdf, Writer.nullWriter());
            var renderer = new PDFRenderer(pdf);
            renderer.setSubsamplingAllowed(true);
            List<byte[]> images = new ArrayList<>();
            List<String> facts = new ArrayList<>();
            for (int i = 0; i < pdf.getNumberOfPages(); i++) {
                var page = pdf.getPage(i).getCropBox();
                var rotation = pdf.getPage(i).getRotation() % 180 != 0;
                float width = rotation ? page.getHeight() : page.getWidth();
                float height = rotation ? page.getWidth() : page.getHeight();
                if (!(width > 0 && height > 0)) throw ResumeReferenceAnalysis.bad("PDF 页面尺寸无效");
                facts.add("第 " + (i + 1) + " 页 · " + Math.round(width * 25.4 / 72) + " × "
                        + Math.round(height * 25.4 / 72) + " 毫米");
                float scale = 1440f / Math.max(width, height);
                images.add(ResumeReferenceAnalysis.jpeg(renderer.renderImage(i, scale, ImageType.RGB)));
            }
            return new ResumeReferenceAnalysis.Document("PDF", reader.lines, images, facts);
        }
    }

    @Override
    protected void processTextPosition(TextPosition position) {
        try {
            var graphics = getGraphicsState();
            var mode = graphics.getTextState().getRenderingMode();
            var color = mode.isFill() ? graphics.getNonStrokingColor() : mode.isStroke() ? graphics.getStrokingColor() : null;
            if (color != null) colors.put(position, String.format(Locale.ROOT, "#%06X", color.toRGB() & 0xffffff));
        } catch (IOException ignored) {
            // PDF pattern colors cannot always be reduced to one RGB color.
        }
        super.processTextPosition(position);
    }

    @Override
    protected void writeString(String value, List<TextPosition> positions) {
        if (lines.size() + pageRuns.size() >= 900) return;
        if (!positions.isEmpty()) {
            var first = positions.getFirst();
            var last = positions.getLast();
            if (first.getXDirAdj() - endX > 32) finishLine();
            if (Float.isNaN(startX)) startX = first.getXDirAdj();
            endX = last.getXDirAdj() + last.getWidthDirAdj();
        }
        line.append(value);
        for (var position : positions) {
            if (position.getUnicode() == null || position.getUnicode().isBlank()) continue;
            String font = position.getFont() == null ? null : position.getFont().getName();
            if (font != null) font = font.replaceFirst("^[A-Z]{6}\\+", "");
            double scale = position.getYScale();
            Double points = scale > 0 && Double.isFinite(scale) ? Math.round(scale * 10) / 10.0 : null;
            styles.add(new ResumeReferenceAnalysis.Style(font, points, colors.get(position)));
        }
    }

    @Override protected void writeWordSeparator() { line.append(' '); }
    @Override protected void writeLineSeparator() { finishLine(); }

    @Override
    protected void writePageEnd() {
        finishLine();
        var ordered = columnOrder(pageRuns, getCurrentPage().getCropBox().getWidth());
        ordered.forEach(run -> lines.add(run.line()));
        pageRuns.clear();
        colors.clear();
    }

    private void finishLine() {
        if (!line.isEmpty() && !line.toString().isBlank() && lines.size() + pageRuns.size() < 900)
            pageRuns.add(new TextRun(new ResumeReferenceAnalysis.Line(line.toString().strip(), getCurrentPageNo(),
                    List.copyOf(styles)), startX, endX));
        line.setLength(0);
        styles.clear();
        startX = Float.NaN;
        endX = Float.NaN;
    }

    private static List<TextRun> columnOrder(List<TextRun> runs, float pageWidth) {
        List<TextRun> left = new ArrayList<>();
        List<TextRun> right = new ArrayList<>();
        for (float divider = pageWidth * 0.2f; divider < pageWidth * 0.8f; divider += 8) {
            left.clear();
            right.clear();
            for (var run : runs) {
                if (run.end() <= divider - 10) left.add(run);
                else if (run.start() >= divider + 10) right.add(run);
            }
            if (left.size() + right.size() == runs.size() && left.size() >= 3 && right.size() >= 3
                    && hasWideText(left, pageWidth) && hasWideText(right, pageWidth)) {
                if (runs.getFirst() == right.getFirst()) {
                    right.addAll(left);
                    return right;
                }
                left.addAll(right);
                return left;
            }
        }
        return runs;
    }

    private static boolean hasWideText(List<TextRun> runs, float pageWidth) {
        return runs.stream().anyMatch(run -> run.end() - run.start() > pageWidth * 0.12f);
    }
}
