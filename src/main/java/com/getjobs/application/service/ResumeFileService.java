package com.getjobs.application.service;

import org.apache.pdfbox.Loader;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.xml.sax.Attributes;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.parsers.SAXParserFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipInputStream;

/** Imports content only. The user checks the extracted text before saving a master. */
@Service
public class ResumeFileService {
    private static final int MAX_FILE = 5 * 1024 * 1024;
    private static final int MAX_XML = 2 * 1024 * 1024;
    public record Imported(String content, List<String> warnings) {}

    public String extract(MultipartFile file) {
        return inspect(file).content();
    }

    public Imported inspect(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > MAX_FILE) throw bad("请选择 5 MB 以内的简历文件");
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        try {
            byte[] bytes;
            try (var input = file.getInputStream()) { bytes = input.readNBytes(MAX_FILE + 1); }
            if (bytes.length > MAX_FILE) throw bad("文件超过 5 MB");
            String content;
            List<String> warnings = new ArrayList<>();
            if (name.endsWith(".pdf")) {
                content = pdf(bytes,warnings);
                warnings.add("PDF 按文字位置提取，双栏或表格布局的阅读顺序需人工核对；源文件样式不随文字导入。");
            }
            else if (name.endsWith(".docx")) content = docx(bytes, warnings);
            else if (name.endsWith(".txt") || name.endsWith(".md")) content = decode(bytes);
            else throw bad("支持 PDF、DOCX、TXT 和 Markdown；旧版 DOC 请另存为 DOCX");
            if (content.isBlank()) throw bad("未提取到文字。请检查本机 OCR 语言包，或直接粘贴简历正文");
            ResumeService.requireText(content, "提取的正文", ResumeService.MAX_TEXT);
            return new Imported(content, warnings);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw bad("无法读取文件，请检查文件是否损坏或加密，也可以直接粘贴正文");
        }
    }

    private String pdf(byte[] bytes,List<String> warnings) throws IOException {
        try (var document = Loader.loadPDF(bytes)) {
            if (document.getNumberOfPages() > 20) throw bad("请导入 20 页以内的简历 PDF");
            if (!document.getCurrentAccessPermission().canExtractContent()) throw bad("此 PDF 不允许提取文字，请使用未加密文件");
            return ResumePageReader.read(document,warnings);
        }
    }

    private String decode(byte[] bytes) throws CharacterCodingException {
        if (bytes.length >= 2 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xfe)
            return StandardCharsets.UTF_16LE.decode(ByteBuffer.wrap(bytes, 2, bytes.length - 2)).toString();
        if (bytes.length >= 2 && bytes[0] == (byte) 0xfe && bytes[1] == (byte) 0xff)
            return StandardCharsets.UTF_16BE.decode(ByteBuffer.wrap(bytes, 2, bytes.length - 2)).toString();
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            return text.startsWith("\ufeff") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            throw bad("文本编码无法识别，请另存为 UTF-8 后导入");
        }
    }

    private String docx(byte[] bytes, List<String> warnings) throws Exception {
        byte[] xml = wordParts(bytes, Set.of("word/document.xml")).get("word/document.xml");
        if (xml == null) throw bad("没有找到 DOCX 正文，请检查文件格式");
        SAXParserFactory factory = SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        StringBuilder text = new StringBuilder();
        String word = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
        factory.newSAXParser().parse(new ByteArrayInputStream(xml), new DefaultHandler() {
            private boolean inText;
            @Override public void startElement(String uri, String local, String qName, Attributes attributes) {
                if (!word.equals(uri)) return;
                if (local.equals("tbl") && warnings.isEmpty()) warnings.add("检测到 Word 表格，正文按单元格顺序提取，请核对字段与经历的对应关系。");
                if (local.equals("txbxContent")) warnings.add("检测到文本框，请核对正文阅读顺序。");
                if (local.equals("t")) inText = true;
                if (local.equals("tab")) text.append('\t');
                if (local.equals("br")) text.append('\n');
            }
            @Override public void characters(char[] chars, int start, int length) {
                if (inText) text.append(chars, start, length);
            }
            @Override public void endElement(String uri, String local, String qName) {
                if (!word.equals(uri)) return;
                if (local.equals("t")) inText = false;
                if (local.equals("p")) text.append('\n');
            }
        });
        return text.toString();
    }

    static Map<String, byte[]> wordParts(byte[] bytes, Set<String> names) throws IOException {
        Map<String, byte[]> parts = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            int entries = 0, expanded = 0;
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++entries > 2000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "DOCX 文件结构过大");
                // Bound every entry as well as the total expanded bytes, including skipped images.
                byte[] data = zip.readNBytes(MAX_XML + 1);
                expanded += data.length;
                if (data.length > MAX_XML || expanded > 10 * MAX_XML)
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "DOCX 解压后的内容过大");
                if (names.contains(entry.getName())) parts.put(entry.getName(), data);
                if (parts.size() == names.size()) break;
            }
        }
        return parts;
    }

    private ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
}
