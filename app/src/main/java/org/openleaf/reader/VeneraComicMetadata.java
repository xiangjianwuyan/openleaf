/**
 * 文件名：VeneraComicMetadata.java
 * 所属模块：Android / 本地漫画归档
 * 文件职责：在一次 ZIP 读取中收集有界的 JSON 与 XML，补齐书目信息并还原 Next 的扁平章节。
 */
package org.openleaf.reader;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.openleaf.reader.core.ComicChapters;
import org.openleaf.reader.core.ComicFlow;
import org.openleaf.reader.core.ComicInfo;
import org.openleaf.reader.core.TagIndex;
import org.openleaf.reader.core.VeneraComicsFormat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 每本漫画独立使用；侧车缺失、过大、重名或损坏都不能阻断原有的按目录阅读。 */
final class VeneraComicMetadata {
    private final VeneraComicsFormat.BookRoot root = new VeneraComicsFormat.BookRoot();
    private final Sidecar json = new Sidecar(VeneraComicsFormat.MAX_METADATA_BYTES);
    private final Sidecar xml = new Sidecar(ComicInfo.MAX_XML_BYTES);
    private JSONObject parsed;
    private ComicInfo info;

    /** 两种文件分别限长、判重。可选字段失效后继续由外层读完整个条目，保证 CRC 仍会核对。 */
    private static final class Sidecar extends OutputStream {
        private final long limit;
        private ByteArrayOutputStream bytes;
        private boolean ignored;

        Sidecar(long limit) { this.limit = limit; }

        void reset() {
            bytes = null;
            ignored = false;
        }

        OutputStream begin() {
            if (bytes != null) ignored = true;
            if (ignored) return null;
            bytes = new ByteArrayOutputStream();
            return this;
        }

        @Override public void write(int value) {
            if (bytes.size() >= limit) ignored = true;
            if (!ignored) bytes.write(value);
        }

        @Override public void write(byte[] data, int offset, int count) {
            if (count > limit - bytes.size()) ignored = true;
            if (!ignored) bytes.write(data, offset, count);
        }

        byte[] content() { return bytes == null || ignored ? null : bytes.toByteArray(); }
    }

    /** 每个非目录条目都要经过此处。后续文件否定共同目录时，丢弃该目录下暂收的清单。 */
    OutputStream capture(String name) {
        String previous = root.prefix();
        root.accept(name);
        String prefix = root.prefix();
        if (!previous.equals(prefix)) {
            json.reset();
            xml.reset();
            parsed = null;
            info = null;
        }
        if (!name.startsWith(prefix)) return null;
        String relative = name.substring(prefix.length());
        // 重名会让原侧车失效；已读取过的合并结果也不能继续包含第一份文件的字段。
        if ("metadata.json".equalsIgnoreCase(relative)) {
            parsed = null;
            info = null;
            return json.begin();
        }
        if ("ComicInfo.xml".equalsIgnoreCase(relative)) {
            info = null;
            return xml.begin();
        }
        return null;
    }

    /** 没有清单标记时不把章节文件夹提升为书根，以免章内 XML 冒充全书元数据。 */
    String bookRoot() { return json.bytes == null ? "" : root.prefix(); }

    /** 只能在所有条目收集完成后读取，书名和作者仍以 XML 为先。 */
    ComicInfo info() {
        if (info == null) {
            byte[] data = root.prefix().equals(bookRoot()) ? xml.content() : null;
            info = supplement(ComicInfo.parse(data));
        }
        return info;
    }

    /** Android 的 JSON 解析器递归处理对象和数组，解析前限制嵌套深度，忽略字符串内部的括号。 */
    static JSONObject parse(byte[] data) throws IOException {
        String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (quoted && c == '\\') i++;
            else if (c == '"') quoted = !quoted;
            else if (!quoted && (c == '[' || c == '{')) {
                if (++depth > 48) throw new IOException("漫画元数据嵌套过深");
            } else if (!quoted && (c == ']' || c == '}')) {
                if (--depth < 0) throw new IOException("漫画元数据结构错误");
            } else if (!quoted && (c == '\'' || c == '/' || c == '#')) {
                throw new IOException("漫画元数据不是标准 JSON");
            }
        }
        if (quoted || depth != 0) throw new IOException("漫画元数据未闭合");
        try {
            JSONTokener tokens = new JSONTokener(json);
            Object root = tokens.nextValue();
            if (!(root instanceof JSONObject) || tokens.nextClean() != 0)
                throw new IOException("漫画元数据必须是单个对象");
            return (JSONObject) root;
        } catch (JSONException malformed) {
            throw new IOException("漫画元数据格式错误", malformed);
        }
    }

    /**
     * X 将章节顺序编码在对象的书写顺序中，JSONObject.keys() 在不同运行时不保证这个顺序。
     * 仅对已通过大小、深度和格式检查的 meta.json 重读章节键，支持平铺和按卷分组两种结构。
     */
    static Map<String, String> chapterTitles(byte[] validated) {
        JSONTokener in = new JSONTokener(new String(validated, StandardCharsets.UTF_8));
        Map<String, String> titles = new LinkedHashMap<>();
        try {
            in.nextClean(); // 已校验的根对象起始符
            do {
                Object key = in.nextValue();
                if (in.nextClean() != ':') return Collections.emptyMap();
                if ("chapters".equals(key)) {
                    if (in.nextClean() != '{' || !readTitles(in, titles, true)) return Collections.emptyMap();
                    return titles;
                }
                in.nextValue();
            } while (in.nextClean() == ',');
        } catch (JSONException malformed) {
            // 可选目录不能让一本已有正文的漫画导入失败。
        }
        return Collections.emptyMap();
    }

    /** 分组只展开一层；同一 ID 若出现在多个卷中，无法唯一关联图片目录。 */
    private static boolean readTitles(JSONTokener in, Map<String, String> titles, boolean allowGroups)
            throws JSONException {
        if (in.nextClean() == '}') return true;
        in.back();
        char separator;
        do {
            Object id = in.nextValue();
            if (!(id instanceof String) || in.nextClean() != ':') return false;
            if (in.nextClean() == '{') {
                if (!allowGroups || !readTitles(in, titles, false)) return false;
            } else {
                in.back();
                Object title = in.nextValue();
                if (!(title instanceof String) || titles.put((String) id, (String) title) != null) return false;
            }
            separator = in.nextClean();
        } while (separator == ',');
        return separator == '}';
    }

    private JSONObject metadata() {
        if (json.bytes == null || json.ignored) return null;
        try {
            if (parsed == null) parsed = parse(json.content());
            return parsed;
        } catch (IOException malformed) {
            json.ignored = true;
            return null;
        }
    }

    /** 只在已验证的正文条目内选择共享封面，不能由 JSON 指向其他文件。 */
    String sharedCover(List<String> pages) {
        JSONObject meta = metadata();
        Object cover = meta == null ? null : meta.opt("cover");
        if (!(cover instanceof String)) return null;
        try {
            String name = root.prefix() + VeneraComicsFormat.ArchivePaths.imageReference((String) cover);
            return pages.contains(name) ? name : null;
        } catch (IOException invalid) {
            // 普通 CBZ 的封面字段可选；无效时仍可从已校验的正文选取缩略图。
            return null;
        }
    }

    List<String> tags() {
        List<String> labels = tags(metadata());
        return labels.isEmpty() ? normalizedTags(new JSONArray(info().tags())) : labels;
    }

    /** 标签是可选信息。按书库规则规范化并保留首次拼写，个别无效值不影响正文导入。 */
    static List<String> tags(JSONObject meta) {
        JSONArray raw = meta == null ? null : meta.optJSONArray("tags");
        if (raw == null) return Collections.emptyList();
        return normalizedTags(raw);
    }

    private static List<String> normalizedTags(JSONArray raw) {
        Map<String, String> valid = new LinkedHashMap<>();
        for (int i = 0; i < raw.length() && valid.size() < TagIndex.MAX_BOOK_TAGS; i++) {
            Object value = raw.opt(i);
            if (!(value instanceof String)) continue;
            try {
                String label = TagIndex.normalizeTag((String) value);
                valid.putIfAbsent(label.toLowerCase(Locale.ROOT), label);
            } catch (IOException invalid) {
                // 不让单项错误连带丢掉后面的有效标签。
            }
        }
        return new ArrayList<>(valid.values());
    }

    /**
     * Next 按整份清单验证书名、作者、标签。有书名时即使作者和标签为空也写齐三项，
     * 缺少书名则仅保留已知信息，让书库继续使用文件名。字段顺序固定，供两种副本共用。
     */
    static StringBuilder bookFields(String title, String author, List<String> tags) {
        StringBuilder json = new StringBuilder("{");
        if (!title.isEmpty()) json.append("\"title\":").append(JSONObject.quote(title));
        if (!title.isEmpty() || !author.isEmpty()) {
            if (json.length() > 1) json.append(',');
            json.append("\"author\":").append(JSONObject.quote(author));
        }
        if (!title.isEmpty() || !tags.isEmpty()) {
            if (json.length() > 1) json.append(',');
            json.append("\"tags\":").append(new JSONArray(tags));
        }
        return json;
    }

    ComicInfo supplement(ComicInfo xml) {
        JSONObject meta = metadata();
        if (meta == null) return xml;
        Object title = meta.opt("title");
        Object author = meta.opt("author");
        return xml.withFallback(title instanceof String ? (String) title : "",
                author instanceof String ? (String) author : "");
    }

    /** 解压目录可能带有其他应用的同名文件，只复制可识别的书目字段和覆盖全部正文的分章。 */
    byte[] folderMarker(List<String> images) throws IOException {
        JSONObject meta = metadata();
        ComicInfo fields = info();
        // 无清单也无书名时沿用空标记。不能把目录名写进指纹，避免同一批图片换目录后重复入库。
        if (meta == null && fields.title.isEmpty()) return "{}".getBytes(StandardCharsets.UTF_8);
        StringBuilder json = bookFields(fields.title, fields.author, tags());
        if (xml.bytes != null || (meta != null && (meta.optJSONArray("chapters") != null
                || meta.opt("cover") instanceof String))) {
            List<String> entries = new ArrayList<>(images);
            entries.add("metadata.json");
            List<String> pages = ComicFlow.imagePages(entries);
            // 解压后再导入的副本仍可用正文作封面；独立封面、缺失页和越界路径不写入引用。
            String shared = sharedCover(pages);
            if (shared != null) {
                if (json.length() > 1) json.append(',');
                json.append("\"cover\":").append(JSONObject.quote(shared));
            }
            List<String> labels = new ArrayList<>();
            // 和实际阅读时使用同一优先级：完整的 JSON 章表优先，缺失或断页再尝试 XML。
            List<ComicFlow.Segment> chapters = split(pages, labels);
            if (!chapters.isEmpty()) {
                if (json.length() > 1) json.append(',');
                json.append("\"chapters\":[");
                int start = 1;
                for (ComicFlow.Segment chapter : chapters) {
                    int end = start + chapter.images.size() - 1;
                    appendRange(json, labels.get(chapter.chapter - 1), start, end);
                    start = end + 1;
                }
                json.append(']');
            }
        }
        byte[] result = json.append('}').toString().getBytes(StandardCharsets.UTF_8);
        return result.length <= VeneraComicsFormat.MAX_METADATA_BYTES ? result : "{}".getBytes(StandardCharsets.UTF_8);
    }

    /** 两类本地副本共用固定的字段顺序和从 1 起算的闭区间，避免重复导入时改变文件指纹。 */
    static void appendRange(StringBuilder json, String label, int start, int end) {
        if (start > 1) json.append(',');
        json.append("{\"title\":").append(JSONObject.quote(label)).append(",\"start\":")
                .append(start).append(",\"end\":").append(end).append('}');
    }

    /**
     * Next 使用从 1 起算的闭区间，独立封面不参与编号。只在整本页码连续、没有重叠或缺页时
     * 采用清单，否则交回目录推断。缓存 ID 与标题分离，同名章节也不会互相覆盖。
     */
    List<ComicFlow.Segment> split(List<String> pages, List<String> titles) {
        List<ComicFlow.Segment> chapters = split(metadata(), pages, titles, bookRoot());
        if (!chapters.isEmpty()) return chapters;
        return ComicChapters.fromRanges(info().chapterRanges(pages.size()), pages, titles, bookRoot());
    }

    private static List<ComicFlow.Segment> split(JSONObject meta, List<String> pages, List<String> titles, String root) {
        JSONArray ranges = meta == null ? null : meta.optJSONArray("chapters");
        if (ranges == null || ranges.length() < 2 || ranges.length() > ComicChapters.MAX_CHAPTERS)
            return Collections.emptyList();
        List<ComicChapters.Range> entries = new ArrayList<>();
        for (int i = 0; i < ranges.length(); i++) {
            JSONObject range = ranges.optJSONObject(i);
            if (range == null || !(range.opt("title") instanceof String)
                    || !(range.opt("start") instanceof Integer) || !(range.opt("end") instanceof Integer))
                return Collections.emptyList();
            entries.add(new ComicChapters.Range(range.optString("title"), range.optInt("start"), range.optInt("end")));
        }
        return ComicChapters.fromRanges(entries, pages, titles, root);
    }
}
