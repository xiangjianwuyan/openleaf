package org.openleaf.reader.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
    private static final int MAX_XML_BYTES = 256 * 1024;
    private static final int MAX_DEPTH = 32;
    private static final ComicInfo EMPTY = new ComicInfo("", "", "");

    public final String title;
    public final String author;
    public final String description;

    private ComicInfo(String title, String author, String description) {
        this.title = title;
        this.author = author;
        this.description = description;
    }

    public String titleOr(String fallback) { return title.isEmpty() ? fallback : title; }

    /** Use the validated non-directory names, accepting a single root ComicInfo.xml. */
    public static ComicInfo read(ZipFile zip, List<String> names) {
        String name = null;
        for (String candidate : names) {
            if (!"ComicInfo.xml".equalsIgnoreCase(candidate)) continue;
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
            String xml = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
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
                case "Summary": limit = 8192; break;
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
            add(details, "Series", "系列：");
            add(details, "Volume", "卷号：");
            add(details, "Number", "期号：");
            String summary = values.getOrDefault("Summary", "");
            String description = String.join(" · ", details);
            if (!summary.isEmpty()) description += (description.isEmpty() ? "" : "\n\n") + summary;
            return new ComicInfo(values.getOrDefault("Title", ""),
                    values.getOrDefault("Writer", values.getOrDefault("Penciller", "")), description);
        }

        private void add(List<String> details, String key, String label) {
            if (values.containsKey(key)) details.add(label + values.get(key));
        }
    }
}
