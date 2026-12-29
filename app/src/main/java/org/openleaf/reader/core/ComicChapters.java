package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 阶段 2-B 下半场：把两种「章节来源」归一化为 {@link ComicFlow.Segment} 列表（纯 JVM）。
 *
 * <p>来源 A：同一目录下的多个 CBZ/ZIP 文件，按文件名自然序，每个文件一章。
 * 来源 B：单个 CBZ 内的子目录（如 {@code ch01/}、{@code 第02话/}），按目录分章；
 * 若所有图片都在根目录（无有效子目录）则退化为单章，保持旧行为。</p>
 *
 * <p>章节 eid 必须稳定（force-stop 冷启动后仍能对上）：来源 A 用文件名，
 * 来源 B 用目录名；两者都做安全化，去掉路径分隔与非法字符。</p>
 */
public final class ComicChapters {
    private ComicChapters() { }

    /** 条目数/名称上限，与 ComicFlow 一致，防止恶意归档制造海量章节。 */
    public static final int MAX_CHAPTERS = 2000;

    /**
     * 来源 A：同目录多文件 → 每文件一章。
     * @param fileNames 已按自然序排列（本方法内部仍会再排一次保证确定性）的 CBZ/ZIP 文件名
     * @param imagesPerFile 文件名 → 该文件的图片条目名列表（已经过 ComicFlow.imagePages 过滤）
     */
    public static List<ComicFlow.Segment> fromFiles(List<String> fileNames,
                                                    java.util.Map<String, List<String>> imagesPerFile) {
        if (fileNames == null || fileNames.isEmpty()) return Collections.emptyList();
        List<String> names = new ArrayList<>(fileNames);
        names.sort(VeneraComicsFormat::comparePaths);
        List<ComicFlow.Segment> out = new ArrayList<>();
        for (String name : names) {
            if (out.size() >= MAX_CHAPTERS) break;
            List<String> images = imagesPerFile == null ? null : imagesPerFile.get(name);
            if (images == null || images.isEmpty()) continue;
            out.add(new ComicFlow.Segment(out.size() + 1, stableId(name), images));
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * 来源 B：单包内子目录 → 每目录一章。
     * 图片路径形如 {@code ch01/001.jpg} 时取 {@code ch01} 为章；根目录图片（无 /）归入单章 ""。
     * 若只有根目录图片或只有一个子目录，返回一个单章（保持旧「整包连读」行为）。
     */
    public static List<ComicFlow.Segment> fromEntryNames(List<String> imageNames) {
        if (imageNames == null || imageNames.isEmpty()) return Collections.emptyList();
        java.util.Map<String, List<String>> grouped = new java.util.LinkedHashMap<>();
        List<String> rootImages = new ArrayList<>();
        for (String raw : imageNames) {
            if (!ComicFlow.isImage(raw) || !ComicFlow.safeEntry(raw)) continue;
            int slash = raw.lastIndexOf('/');
            if (slash <= 0) { rootImages.add(raw); continue; }
            String dir = raw.substring(0, slash);
            grouped.computeIfAbsent(dir, k -> new ArrayList<>()).add(raw);
        }
        // 按目录名自然序排列，保证章节顺序确定
        List<String> dirs = new ArrayList<>(grouped.keySet());
        dirs.sort(VeneraComicsFormat::comparePaths);
        // 超限时由阅读器退回整本连读，不能只展示前 2000 章并丢弃剩下的页。
        if (dirs.size() + (rootImages.isEmpty() ? 0 : 1) > MAX_CHAPTERS) return Collections.emptyList();
        java.util.Set<String> used = new java.util.HashSet<>();
        List<ComicFlow.Segment> out = new ArrayList<>();
        if (!rootImages.isEmpty()) {
            rootImages.sort(VeneraComicsFormat::comparePaths);
            used.add("root");
            out.add(new ComicFlow.Segment(1, "root", rootImages));
        }
        for (String dir : dirs) {
            List<String> imgs = grouped.get(dir);
            imgs.sort(VeneraComicsFormat::comparePaths);
            // 不同章节可能在替换符号、转小写或截断后同名，缓存目录必须一章一个。
            String base = stableId(dir);
            String id = base;
            for (int n = out.size() + 1; !used.add(id); n++) {
                String suffix = "_" + n;
                id = base.substring(0, Math.min(base.length(), 80 - suffix.length())) + suffix;
            }
            out.add(new ComicFlow.Segment(out.size() + 1, id, imgs));
        }
        return Collections.unmodifiableList(out);
    }

    /** 展示原始目录名，缓存和进度仍用稳定编号。只去掉已确认的书根，不把同名的不同卷混在一起。 */
    public static String directoryTitle(ComicFlow.Segment segment, String bookRoot) {
        String path = segment.images.get(0);
        int slash = path.lastIndexOf('/');
        if (slash < bookRoot.length()) return "根目录";
        String label = path.substring(bookRoot.length(), slash);
        return cacheTitle(label);
    }

    /** 章标题占缓存清单中的一列，不得通过换行或分隔符破坏下一条记录。 */
    private static String cacheTitle(String label) {
        return label.replace('|', '｜').replace('\n', ' ').replace('\r', ' ');
    }

    /** Next 导出的 JSON 和 XML 都采用从 1 开始、包含末页的区间。 */
    public static final class Range {
        private final String title;
        private final int start, end;

        public Range(String title, int start, int end) {
            this.title = title.trim();
            this.start = start;
            this.end = end;
        }
    }

    /** 完整、连续且恰好覆盖全部平铺正文时才提交章表，失败不向下一个候选泄漏部分章名。 */
    public static List<ComicFlow.Segment> fromRanges(List<Range> ranges, List<String> pages,
                                                      List<String> titles, String root) {
        if (ranges.size() < 2 || ranges.size() > MAX_CHAPTERS) return Collections.emptyList();
        for (String page : pages) {
            if (!page.startsWith(root) || page.indexOf('/', root.length()) >= 0) return Collections.emptyList();
        }
        int next = 1;
        for (Range range : ranges) {
            if (range.title.isEmpty() || range.title.length() > 512 || range.start != next
                    || range.end < range.start || range.end > pages.size()) return Collections.emptyList();
            next = range.end + 1;
        }
        if (next != pages.size() + 1) return Collections.emptyList();
        List<ComicFlow.Segment> result = new ArrayList<>();
        for (Range range : ranges) {
            titles.add(cacheTitle(range.title));
            result.add(new ComicFlow.Segment(result.size() + 1, "range_" + range.start,
                    pages.subList(range.start - 1, range.end)));
        }
        return result;
    }

    /** 只接收生成器本身能写出的单段目录名，中文章节和旧缓存共用这一条规则。 */
    public static boolean validCacheId(String id) {
        return id != null && id.length() <= 80 && id.equals(stableId(id));
    }

    /** 稳定章节 ID：小写化 + 非法字符替换为下划线 + 长度截断，保证跨会话一致。 */
    public static String stableId(String raw) {
        String s = raw == null ? "" : raw.toLowerCase(Locale.ROOT).trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length() && sb.length() < 80; i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c >= '\u4e00' && c <= '\u9fff';
            sb.append(ok ? c : '_');
        }
        String id = sb.toString();
        return id.isEmpty() ? "chapter" : id;
    }

    /**
     * 从章节列表生成全局页 key 列表（与 FlatFlow.at(i).key 逐字一致）。
     * 供进度存储做「旧指纹 → 新全局 key」映射的对照表。
     */
    public static List<String> globalKeys(List<ComicFlow.Segment> segments) {
        List<String> keys = new ArrayList<>();
        if (segments == null) return keys;
        for (ComicFlow.Segment seg : segments)
            for (int i = 0; i < seg.images.size(); i++)
                keys.add(seg.eid + ":" + i);
        return keys;
    }
}
