package org.openleaf.reader.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;

/**
 * 漫画核心（纯 JVM，无 Android 依赖）：CBZ/ZIP 安全页索引 + 跨章连读分段全局索引。
 *
 * 设计借鉴 Venera-Next的「分段 + 全局扁平索引 + 双向预取 + 锚点恢复」
 * 与 XY-Music/Venera 的路径安全边界思想，由 OpenLeaf 自行用 Java 重写。
 */
public final class ComicFlow {
    private ComicFlow() { }

    // ---------- 1. ZIP 条目安全判定 ----------

    public static final int MAX_ENTRIES = 30000;
    public static final long MAX_UNCOMPRESSED = 512L * 1024 * 1024;
    public static final long MAX_ENTRY_BYTES = 64L * 1024 * 1024;
    // Venera 支持 .jpe 形式的 JPEG，扫描、解包和阅读须使用同一扩展名集合。
    private static final Pattern IMAGE_EXT = Pattern.compile("(?i)\\.(png|jpe?g|jpe|gif|webp|bmp|avif|heic)$");

    /** ZIP 路径安全检查：拒绝绝对路径、反斜杠、盘符、.. 越界。 */
    public static boolean safeEntry(String name) {
        return VeneraComicsFormat.safeArchiveEntry(name);
    }

    /** 是否图片条目（按扩展名）。 */
    public static boolean isImage(String name) { return name != null && IMAGE_EXT.matcher(name).find(); }

    /** 仅用于已有图片扩展名的路径。只有主名恰为 cover 的图片才是独立封面，不能吞掉 cover.extra.jpg。 */
    public static boolean isNamedCoverImage(String path) {
        int start = path.lastIndexOf('/') + 1;
        return path.regionMatches(true, start, "cover.", 0, 6) && path.lastIndexOf('.') == start + 5;
    }

    /** 自然排序：多位数字按数值比较（2 在 10 前），前导零不影响。 */
    public static int naturalCompare(String a, String b) {
        if (a == null || b == null) {
            if (a == b) return 0;
            return a == null ? -1 : 1;
        }
        // VeneraNext compares filename parts case-insensitively. Keep the
        // existing numeric-equivalence contract (001 == 1) and let callers
        // add a deterministic raw-name tie-break when they need one.
        a = a.toLowerCase(Locale.ROOT);
        b = b.toLowerCase(Locale.ROOT);
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i), cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int ia = i, ib = j;
                while (ia < a.length() && Character.isDigit(a.charAt(ia))) ia++;
                while (ib < b.length() && Character.isDigit(b.charAt(ib))) ib++;
                // 跳过前导零（保留至少一位），再比较有效位数与逐位数值
                int sa = i, sb = j;
                while (sa < ia - 1 && a.charAt(sa) == '0') sa++;
                while (sb < ib - 1 && b.charAt(sb) == '0') sb++;
                int lenA = ia - sa, lenB = ib - sb;
                if (lenA != lenB) return Integer.compare(lenA, lenB);
                for (int k = 0; k < lenA; k++) {
                    int da = a.charAt(sa + k) - '0', db = b.charAt(sb + k) - '0';
                    if (da != db) return Integer.compare(da, db);
                }
                i = ia; j = ib;
            } else {
                if (ca != cb) return Character.compare(ca, cb);
                i++; j++;
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    /** 漫画入库元数据：页数 + 封面条目名（阶段 2-B）。 */
    public static final class ComicMeta {
        public final int pageCount;
        public final String coverEntry;
        public ComicMeta(int pageCount, String coverEntry) {
            this.pageCount = pageCount;
            this.coverEntry = coverEntry;
        }
    }

    /** 一次归档检索的结果。封面可以指向正文，也可以是正文列表之外的独立图片。 */
    public static final class ArchivePages {
        public final List<String> pages;
        public final String coverEntry;

        private ArchivePages(List<String> pages, String cover) {
            this.pages = Collections.unmodifiableList(pages);
            this.coverEntry = cover == null ? pages.get(0) : cover;
        }
    }

    /** 入库和阅读共用同一套页序及封面规则。 */
    public static ComicMeta metaFrom(List<String> entryNames) throws IOException {
        ArchivePages index = archivePages(entryNames);
        return new ComicMeta(index.pages.size(), index.coverEntry);
    }

    /** 从 ZIP 条目列表提取安全图片页，按自然顺序返回相对路径。 */
    public static List<String> imagePages(List<String> entryNames) throws IOException {
        return archivePages(entryNames).pages;
    }

    /** Next 的独立封面只出现在带清单的书根及其直接子章。普通 CBZ 和更深层目录不猜测封面。 */
    public static ArchivePages archivePages(List<String> entryNames) throws IOException {
        if (entryNames == null) throw new IOException("条目列表为空");
        if (entryNames.size() > MAX_ENTRIES) throw new IOException("压缩包条目数超过 " + MAX_ENTRIES);
        String root = VeneraComicsFormat.metadataRoot(entryNames);
        boolean marked = !root.isEmpty() || entryNames.stream().anyMatch("metadata.json"::equalsIgnoreCase);
        List<String> pages = new ArrayList<>();
        List<String> covers = new ArrayList<>();
        String firstChapter = null;
        boolean rootPages = false;
        for (String name : entryNames) {
            if (!safeEntry(name) || !isImage(name) || VeneraComicsFormat.hidden(name)) continue;
            if (marked) {
                int slash = name.indexOf('/', root.length());
                if (slash == name.lastIndexOf('/') || slash < 0) {
                    if (isNamedCoverImage(name)) {
                        covers.add(name);
                        continue;
                    }
                    if (slash < 0) rootPages = true;
                    else {
                        String chapter = name.substring(0, slash);
                        if (firstChapter == null || VeneraComicsFormat.comparePaths(chapter, firstChapter) < 0)
                            firstChapter = chapter;
                    }
                }
            }
            pages.add(name);
        }
        if (pages.isEmpty()) throw new IOException("未找到可用图片页");
        // 中央目录与本地文件头可以按不同次序排列；等值页名也必须落在同一章、同一页。
        pages.sort(VeneraComicsFormat::comparePaths);
        // 只有封面的目录不算章节。第一章无封面时沿用正文，不能让后面的章节抢占书架封面。
        covers.sort(VeneraComicsFormat::comparePaths);
        String chapterCover = null;
        for (String cover : covers) {
            int slash = cover.indexOf('/', root.length());
            if (slash < 0) return new ArchivePages(pages, cover);
            if (!rootPages && chapterCover == null && cover.substring(0, slash).equals(firstChapter))
                chapterCover = cover;
        }
        return new ArchivePages(pages, chapterCover);
    }

    // ---------- 2. 分段 + 全局扁平索引 ----------

    /** 章节分段：稳定章节 ID + 图片页路径列表。 */
    public static final class Segment {
        public final int chapter;
        public final String eid;
        public final List<String> images;

        public Segment(int chapter, String eid, List<String> images) {
            if (chapter < 1) throw new IllegalArgumentException("章节序号从 1 起");
            if (eid == null || eid.isEmpty()) throw new IllegalArgumentException("章节需要稳定 ID");
            if (images == null || images.isEmpty()) throw new IllegalArgumentException("章节需要至少一页");
            this.chapter = chapter;
            this.eid = eid;
            this.images = Collections.unmodifiableList(new ArrayList<>(images));
        }
    }

    /** 图片引用：全局 1-based 索引 → 章节/页序号/图片 key。 */
    public static final class ImageRef {
        public final Segment segment;
        public final int pageIndex; // 0-based within segment
        public final int globalIndex; // 1-based
        public final String key;

        ImageRef(Segment segment, int pageIndex, int globalIndex) {
            this.segment = segment;
            this.pageIndex = pageIndex;
            this.globalIndex = globalIndex;
            this.key = segment.eid + ":" + pageIndex;
        }
    }

    /** 跨章连读的全局索引流：多章图片拼成一个连续流，提供双向映射。 */
    public static final class FlatFlow {
        private final List<Segment> segments = new ArrayList<>();
        private final List<ImageRef> refs = new ArrayList<>();

        public FlatFlow(List<Segment> source) {
            if (source == null) return;
            int global = 1;
            for (Segment segment : source) {
                segments.add(segment);
                for (int i = 0; i < segment.images.size(); i++) refs.add(new ImageRef(segment, i, global++));
            }
        }

        public int size() { return refs.size(); }
        public int chapterCount() { return segments.size(); }

        /** 全局索引（1-based）→ 图片引用，越界返回 null。 */
        public ImageRef at(int globalIndex) {
            if (globalIndex < 1 || globalIndex > refs.size()) return null;
            return refs.get(globalIndex - 1);
        }

        /** 章节号 + 页序号 → 全局索引；找不到返回 -1。 */
        public int indexOf(int chapter, int pageIndex) {
            for (ImageRef ref : refs)
                if (ref.segment.chapter == chapter && ref.pageIndex == pageIndex) return ref.globalIndex;
            return -1;
        }

        /** 当前页所在章之后是否还有章节（用于触发下一章预取）。 */
        private boolean hasChapterAfter(int chapter) {
            for (Segment segment : segments) if (segment.chapter > chapter) return true;
            return false;
        }

        /** 当前页所在章之前是否还有章节（用于触发上一章预取）。 */
        private boolean hasChapterBefore(int chapter) {
            for (Segment segment : segments) if (segment.chapter < chapter) return true;
            return false;
        }

        /** 接近当前章末尾（剩余图片数小于阈值）且后面还有章节时，应预取下一章。 */
        public boolean shouldLoadAfter(int globalIndex, int threshold) {
            if (segments.isEmpty() || globalIndex < 1 || globalIndex > refs.size()) return false;
            int chapter = refs.get(globalIndex - 1).segment.chapter;
            if (!hasChapterAfter(chapter)) return false;
            // 本章剩余页数
            int remaining = 0;
            for (int i = globalIndex; i < refs.size() && refs.get(i).segment.chapter == chapter; i++) remaining++;
            return remaining <= threshold;
        }

        /** 接近当前章开头（前面剩余页数小于阈值）且前面还有章节时，应预取上一章。 */
        public boolean shouldLoadBefore(int globalIndex, int threshold) {
            if (segments.isEmpty() || globalIndex < 1 || globalIndex > refs.size()) return false;
            int chapter = refs.get(globalIndex - 1).segment.chapter;
            if (!hasChapterBefore(chapter)) return false;
            int before = 0;
            for (int i = globalIndex - 1; i >= 0 && refs.get(i).segment.chapter == chapter; i--) before++;
            return before <= threshold;
        }

        /** 在前方插入一章后，锚点索引应如何平移（保证视觉内容不跳动）。 */
        public int anchorAfterPrepend(int anchorGlobalIndex, int insertedImageCount) {
            return Math.max(1, anchorGlobalIndex + insertedImageCount);
        }

        /**
         * 当前页码落在哪一章（按可见图片反推）。返回 chapter 序号，找不到返回 -1。
         */
        public int chapterAt(int globalIndex) {
            ImageRef ref = at(globalIndex);
            return ref == null ? -1 : ref.segment.chapter;
        }
    }

    // ---------- 3. 导入意图记录与恢复 ----------

    /** 导入意图摘要：先写意图，再复制，再校验，最后注册。 */
    public static final class ImportIntent {
        public final String sourceUri;
        public final String targetPath;
        public final String expectedSha256;
        public final long expectedSize;
        public final long createdAt;

        public ImportIntent(String sourceUri, String targetPath, String expectedSha256,
                            long expectedSize, long createdAt) {
            this.sourceUri = sourceUri == null ? "" : sourceUri;
            this.targetPath = targetPath == null ? "" : targetPath;
            this.expectedSha256 = expectedSha256 == null ? "" : expectedSha256;
            this.expectedSize = expectedSize;
            this.createdAt = createdAt;
        }
    }

    /** 恢复判定：只有文件存在、大小一致、哈希一致时才允许完成注册。 */
    public static boolean canResume(ImportIntent intent, long actualSize, String actualSha256) {
        if (intent == null || intent.targetPath.isEmpty()) return false;
        if (intent.expectedSize >= 0 && actualSize != intent.expectedSize) return false;
        if (intent.expectedSha256 != null && !intent.expectedSha256.isEmpty()
                && !intent.expectedSha256.equalsIgnoreCase(actualSha256)) return false;
        return true;
    }
}
