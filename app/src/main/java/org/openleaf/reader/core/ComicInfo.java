package org.openleaf.reader.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

/** Optional CBZ metadata. A bad sidecar does not invalidate an otherwise readable archive. */
public final class ComicInfo {
    /** ZIP 解析和目录生成副本时共用同一上限，避免为不可用的书目信息分配内存。 */
    public static final int MAX_XML_BYTES = 256 * 1024;
    private static final int MAX_DEPTH = 32;
    private static final ComicInfo EMPTY = new ComicInfo("", "", "", Collections.emptyMap());

    public final String title;
    public final String author;
    public final String description;
    private final Map<String, String> fields;

    private ComicInfo(String title, String author, String description, Map<String, String> fields) {
        this.title = title;
        this.author = author;
        this.description = description;
        this.fields = fields;
    }

    public String titleOr(String fallback) { return title.isEmpty() ? fallback : title; }

    /** Venera 的 JSON 只补齐 XML 缺失的字段；两种侧车沿用相同的书名和作者长度限制。 */
    public ComicInfo withFallback(String bookTitle, String writer) {
        return new ComicInfo(title.isEmpty() && bookTitle.length() <= 512 ? bookTitle.trim() : title,
                author.isEmpty() && writer.length() <= 512 ? writer.trim() : author, description, fields);
    }

    /** Next 将分类和普通标签分列导出。这里仅拆分原文，去重与长度限制由书库的标签规则统一处理。 */
    public List<String> tags() {
        List<String> result = new ArrayList<>();
        for (String key : new String[]{"Genre", "Tags"}) {
            String value = fields.get(key);
            if (value == null) continue;
            for (String tag : value.split("[,，]")) {
                if (!tag.trim().isEmpty()) result.add(tag.trim());
            }
        }
        return result;
    }

    /** 只识别 Next 的明确章表格式。先核对 PageCount，不能将普通笔记中的数字误认为目录。 */
    public List<ComicChapters.Range> chapterRanges(int pageCount) {
        String notes = fields.get("Notes");
        String prefix = "Chapters: ";
        if (notes == null || !notes.startsWith(prefix) || !Integer.toString(pageCount).equals(fields.get("PageCount")))
            return Collections.emptyList();
        String[] parts = notes.substring(prefix.length()).split("; ", ComicChapters.MAX_CHAPTERS + 1);
        if (parts.length < 2 || parts.length > ComicChapters.MAX_CHAPTERS) return Collections.emptyList();
        List<ComicChapters.Range> ranges = new ArrayList<>();
        try {
            for (String part : parts) {
                // 标题可能含冒号，只把最后一个分隔符之后的内容作为页码。
                int colon = part.lastIndexOf(": ");
                int dash = part.lastIndexOf('-');
                if (colon < 1 || dash <= colon + 2 || dash == part.length() - 1) return Collections.emptyList();
                int start = Integer.parseInt(part.substring(colon + 2, dash));
                int end = Integer.parseInt(part.substring(dash + 1));
                if (!part.endsWith(": " + start + "-" + end)) return Collections.emptyList();
                ranges.add(new ComicChapters.Range(part.substring(0, colon), start, end));
            }
        } catch (NumberFormatException invalidPage) {
            return Collections.emptyList();
        }
        return ranges;
    }

    /** 只认可书根下唯一的 ComicInfo.xml，与 Venera 清单使用同一层目录。 */
    public static ComicInfo read(ZipFile zip, List<String> names) {
        String name = null;
        String root = VeneraComicsFormat.metadataRoot(names);
        for (String candidate : names) {
            if (!candidate.startsWith(root) || !"ComicInfo.xml".equalsIgnoreCase(candidate.substring(root.length()))) continue;
            if (name != null) return EMPTY;
            name = candidate;
        }
        if (name == null) return EMPTY;
        ZipEntry entry = zip.getEntry(name);
        if (entry == null || entry.getSize() < 1 || entry.getSize() > MAX_XML_BYTES) return EMPTY;
        try (InputStream in = zip.getInputStream(entry)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream((int) entry.getSize());
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (n > MAX_XML_BYTES - bytes.size()) return EMPTY;
                bytes.write(buffer, 0, n);
            }
            return parse(bytes.toByteArray());
        } catch (IOException unavailable) {
            return EMPTY;
        }
    }

    /** 随机读取书目与阅读器单次流式解压都走相同的大小、编码和 XML 结构校验。 */
    public static ComicInfo parse(byte[] data) {
        if (data == null || data.length == 0 || data.length > MAX_XML_BYTES) return EMPTY;
        try {
            String xml = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
            if (xml.startsWith("\uFEFF")) xml = xml.substring(1);
            // Parse the exact decoded characters checked here, not a separately encoded input.
            // XML's case-sensitive DOCTYPE token is the only way to declare custom entities.
            if (xml.contains("<!DOCTYPE")) return EMPTY;
            Fields fields = new Fields();
            SAXParserFactory.newInstance().newSAXParser().parse(new InputSource(new StringReader(xml)), fields);
            return fields.result();
        } catch (IOException | ParserConfigurationException | SAXException invalidMetadata) {
            return EMPTY;
        }
    }

    private static final class Fields extends DefaultHandler {
        private final Map<String, String> values = new HashMap<>();
        private int depth;
        private int limit;
        private String field;
        private StringBuilder text;

        @Override public void startElement(String uri, String local, String name, Attributes attrs) throws SAXException {
            if (++depth > MAX_DEPTH || (depth == 1 && !"ComicInfo".equals(name)))
                throw new SAXException("Invalid ComicInfo structure");
            if (depth != 2) { text = null; return; }
            field = name;
            switch (name) {
                case "Title": case "Series": case "Writer": case "Penciller": limit = 512; break;
                case "Volume": case "Number": limit = 64; break;
                case "Summary": case "Genre": case "Tags": limit = 8192; break;
                case "PageCount": limit = 10; break;
                case "Notes": limit = MAX_XML_BYTES; break;
                default: limit = 0;
            }
            text = limit > 0 && !values.containsKey(field) ? new StringBuilder() : null;
        }

        @Override public void characters(char[] chars, int start, int length) {
            if (depth != 2 || text == null) return;
            if (length > limit - text.length()) text = null;
            else text.append(chars, start, length);
        }

        @Override public void endElement(String uri, String local, String name) {
            if (depth-- != 2 || text == null) return;
            String value = text.toString().trim();
            if (!value.isEmpty()) values.put(field, value);
            text = null;
        }

        @Override public InputSource resolveEntity(String publicId, String systemId) throws SAXException {
            throw new SAXException("External ComicInfo entity");
        }
        @Override public void error(SAXParseException error) throws SAXException { throw error; }
        @Override public void fatalError(SAXParseException error) throws SAXException { throw error; }

        private ComicInfo result() {
            List<String> details = new ArrayList<>();
            // Next 用书名兼作系列名。仅去掉完全重复的展示项，独立系列和卷期仍照常保留。
            if (!values.getOrDefault("Title", "").equals(values.get("Series"))) add(details, "Series", "系列：");
            add(details, "Volume", "卷号：");
            add(details, "Number", "期号：");
            String summary = values.getOrDefault("Summary", "");
            String description = String.join(" · ", details);
            if (!summary.isEmpty()) description += (description.isEmpty() ? "" : "\n\n") + summary;
            return new ComicInfo(values.getOrDefault("Title", ""),
                    values.getOrDefault("Writer", values.getOrDefault("Penciller", "")), description, values);
        }

        private void add(List<String> details, String key, String label) {
            if (values.containsKey(key)) details.add(label + values.get(key));
        }
    }
}
