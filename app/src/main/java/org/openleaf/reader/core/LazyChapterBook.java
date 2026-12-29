package org.openleaf.reader.core;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Index-first chapter book. The full parse happens once at open time, then chapter
 * bodies are written to a private UTF-16LE cache file and only a small LRU of
 * decoded chapters stays in memory.
 */
public final class LazyChapterBook implements AutoCloseable {
    private static final int MAX_CACHED_CHAPTERS = 3;

    public static final class Section {
        public final String title;
        public final String chapterKey;
        public final int spineIndex;
        public final int sourceStart;
        public final int charCount;
        public final int byteSize;
        Section(String title, String chapterKey, int spineIndex, int sourceStart, int charCount, int byteSize) {
            this.title = title;
            this.chapterKey = chapterKey;
            this.spineIndex = spineIndex;
            this.sourceStart = sourceStart;
            this.charCount = charCount;
            this.byteSize = byteSize;
        }
    }

    private final String title;
    private final Section[] sections;
    // 每章起点和全书终点均按 UTF-16 码元计数。与本次分章结果同寿命，不持久化，也不混用字节权重。
    private final long[] charStarts;
    private final long[] offsets;
    private final int[] byteLengths;
    private final File cacheFile;
    private final boolean persistentCache;
    private final RandomAccessFile reader;
    private final List<MobiChapters.TocEntry> toc;
    private final LinkedHashMap<Integer, String> loaded =
            new LinkedHashMap<Integer, String>(MAX_CACHED_CHAPTERS + 1, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<Integer, String> eldest) {
                    return size() > MAX_CACHED_CHAPTERS;
                }
            };

    private LazyChapterBook(String title, Section[] sections, long[] offsets, int[] byteLengths,
                            File cacheFile, RandomAccessFile reader) {
        this(title, sections, offsets, byteLengths, cacheFile, reader, java.util.Collections.emptyList(), false);
    }

    private LazyChapterBook(String title, Section[] sections, long[] offsets, int[] byteLengths,
                            File cacheFile, RandomAccessFile reader, List<MobiChapters.TocEntry> toc,
                            boolean persistentCache) {
        this.title = title;
        this.sections = sections;
        // 冷建与缓存命中共用这个入口。只在打开索引时累计一次，滚动和逐章搜索无需重复扫描。
        charStarts = new long[sections.length + 1];
        for (int i = 0; i < sections.length; i++) {
            charStarts[i + 1] = charStarts[i] + Math.max(0, sections[i].charCount);
        }
        this.offsets = offsets;
        this.byteLengths = byteLengths;
        this.cacheFile = cacheFile;
        this.persistentCache = persistentCache;
        this.reader = reader;
        this.toc = toc == null ? java.util.Collections.emptyList()
                : java.util.Collections.unmodifiableList(toc);
    }

    public static LazyChapterBook open(File file, String format, File cacheDir) throws Exception {
        return open(file, format, cacheDir, ChapterRule.conservative());
    }

    /**
     * 注入章节规则开书。rule 只影响 TXT/MD 分章；EPUB/MOBI/其他格式分支与 0.26.0 完全一致。
     */
    public static LazyChapterBook open(File file, String format, File cacheDir, ChapterRule rule) throws Exception {
        return open(file, format, cacheDir, rule, null);
    }

    /**
     * P1-3 编码兜底：override 只透传给 TXT/MD 的 openText→TextChapterIndexer；
     * EPUB/MOBI/其他格式分支忽略 override，行为与 0.27.0 完全一致。
     */
    public static LazyChapterBook open(File file, String format, File cacheDir,
                                       ChapterRule rule, Charset override) throws Exception {
        return open(file, format, cacheDir, rule, override, 0L);
    }

    /**
     * P1-3 CPU 防护：matchBudgetMs 只透传给 TXT/MD 的自定义正则匹配路径；
     * 0 表示不设预算，既有 4/5 参数重载口径逐字不变。
     */
    public static LazyChapterBook open(File file, String format, File cacheDir,
                                       ChapterRule rule, Charset override,
                                       long matchBudgetMs) throws Exception {
        return openCached(file, format, cacheDir, rule, override, matchBudgetMs, null);
    }

    /**
     * 带持久化索引缓存的开书入口。命中 {@link BookIndexCache} 时直接加载 .meta + .bin，免全本重扫。
     *
     * @param stableIdentity 可选稳定标识（如 bookId + sha256），使 SAF /proc/self/fd/N 也能命中持久缓存。
     */
    public static LazyChapterBook openCached(File file, String format, File cacheDir,
                                             ChapterRule rule, Charset override,
                                             long matchBudgetMs, String stableIdentity) throws Exception {
        if (cacheDir == null || (!cacheDir.isDirectory() && !cacheDir.mkdirs()))
            throw new IOException("无法创建章节缓存目录");
        String kind = format == null ? "" : format.trim().toLowerCase(java.util.Locale.ROOT);
        if (kind.startsWith(".")) kind = kind.substring(1);
        if (kind.isEmpty()) {
            int dot = file.getName().lastIndexOf('.');
            kind = dot < 0 ? "" : file.getName().substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
        }
        ChapterRule effectiveRule = ("txt".equals(kind) || "md".equals(kind))
                ? (rule == null ? ChapterRule.conservative() : rule) : null;
        Charset effectiveOverride = ("txt".equals(kind) || "md".equals(kind)) ? override : null;
        String cacheKey = BookIndexCache.cacheKey(file, kind, effectiveRule, effectiveOverride, stableIdentity);
        if (cacheKey != null) {
            int maxCachedChapters = "epub".equals(kind) ? BookParser.MAX_EPUB_CHAPTERS
                    : ("mobi".equals(kind) || "prc".equals(kind) || "azw".equals(kind)
                    || "azw3".equals(kind) || "azw4".equals(kind))
                    ? BookParser.MAX_MOBI_CHAPTERS : BookParser.MAX_TEXT_CHAPTERS;
            BookIndexCache.Entry hit = BookIndexCache.load(cacheDir, cacheKey, maxCachedChapters);
            if (hit != null) {
                try {
                    RandomAccessFile access = new RandomAccessFile(hit.binFile, "r");
                    return new LazyChapterBook(hit.title, hit.sections, hit.offsets, hit.byteLengths,
                            hit.binFile, access, hit.toc, true);
                } catch (IOException ignored) {
                    // 回退到冷建索引
                }
            }
        }
        // TXT/MD 走流式索引：不再整本 decode 驻留内存，消除大书打开峰值
        if ("txt".equals(kind) || "md".equals(kind))
            return openText(file, cacheDir, effectiveRule, override, matchBudgetMs, cacheKey);
        // EPUB 走流式索引：逐 spine 写缓存，消除 BookContent 全本驻留（新增唯一分流点）
        if ("epub".equals(kind)) return openEpub(file, cacheDir, cacheKey);
        // MOBI 走流式索引：逐段解码写 UTF-16LE 缓存，消除 BookContent 全本驻留（唯一分流点）
        if ("mobi".equals(kind) || "prc".equals(kind) || "azw".equals(kind) || "azw3".equals(kind) || "azw4".equals(kind))
            return openMobi(file, kind, cacheDir, cacheKey);

        BookParser.BookContent parsed = BookParser.parse(file, format);
        File cache = File.createTempFile("openleaf-chapters-", ".bin", cacheDir);
        List<Section> meta = new ArrayList<Section>(parsed.chapters.size());
        long[] offsets = new long[parsed.chapters.size()];
        int[] lengths = new int[parsed.chapters.size()];
        try (DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(new FileOutputStream(cache), 65536))) {
            for (int i = 0; i < parsed.chapters.size(); i++) {
                BookParser.Chapter chapter = parsed.chapters.get(i);
                byte[] encoded = chapter.text.getBytes(StandardCharsets.UTF_16LE);
                offsets[i] = out.size();
                out.write(encoded);
                lengths[i] = encoded.length;
                String key = chapter.spineIndex >= 0
                        ? "spine:" + chapter.spineIndex + ":" + i
                        : chapter.sourceStart >= 0 ? "src:" + chapter.sourceStart : "chapter:" + i;
                meta.add(new Section(chapter.title, key, chapter.spineIndex, chapter.sourceStart,
                        chapter.text.length(), chapter.text.getBytes(StandardCharsets.UTF_8).length));
            }
            out.flush();
        } catch (Exception failure) {
            if (cache.exists()) cache.delete();
            throw failure;
        }
        return finishOpen(parsed.title, meta.toArray(new Section[0]), offsets, lengths,
                cache, java.util.Collections.emptyList(), cacheDir, cacheKey);
    }

    private static LazyChapterBook finishOpen(String title, Section[] sections, long[] offsets, int[] lengths,
                                              File tempBin, List<MobiChapters.TocEntry> toc,
                                              File cacheDir, String cacheKey) throws IOException {
        File persistentBin = cacheKey == null ? null
                : BookIndexCache.commit(cacheDir, cacheKey, tempBin, title, sections, offsets, lengths, toc);
        File targetFile = persistentBin != null ? persistentBin : tempBin;
        boolean persistent = persistentBin != null;
        RandomAccessFile access;
        try {
            access = new RandomAccessFile(targetFile, "r");
        } catch (IOException failure) {
            if (!persistent && targetFile.exists()) targetFile.delete();
            throw failure;
        }
        return new LazyChapterBook(title, sections, offsets, lengths, targetFile, access, toc, persistent);
    }

    /** TXT/MD 流式打开：正文边读边写缓存，只留章节元数据。override 透传给索引器。 */
    private static LazyChapterBook openText(File file, File cacheDir, ChapterRule rule,
                                            Charset override, long matchBudgetMs, String cacheKey) throws Exception {
        TextChapterIndexer.Result indexed = TextChapterIndexer.index(file, cacheDir, rule, override, matchBudgetMs);
        List<Section> meta = new ArrayList<>(indexed.chapters.size());
        long[] offsets = new long[indexed.chapters.size()];
        int[] lengths = new int[indexed.chapters.size()];
        for (int i = 0; i < indexed.chapters.size(); i++) {
            TextChapterIndexer.ChapterMeta chapter = indexed.chapters.get(i);
            offsets[i] = chapter.offset;
            lengths[i] = chapter.byteSize;
            meta.add(new Section(chapter.title, chapter.chapterKey, chapter.spineIndex,
                    chapter.sourceStart, chapter.charCount, chapter.byteSize));
        }
        return finishOpen(indexed.title, meta.toArray(new Section[0]), offsets, lengths,
                indexed.cacheFile, java.util.Collections.emptyList(), cacheDir, cacheKey);
    }

    /** EPUB 流式打开：与 openText 的转换循环同构，只新增、不改既有方法。 */
    private static LazyChapterBook openEpub(File file, File cacheDir, String cacheKey) throws Exception {
        EpubChapterIndexer.Result indexed = EpubChapterIndexer.index(file, cacheDir);
        List<Section> meta = new ArrayList<Section>(indexed.chapters.size());
        long[] offsets = new long[indexed.chapters.size()];
        int[] lengths = new int[indexed.chapters.size()];
        for (int i = 0; i < indexed.chapters.size(); i++) {
            EpubChapterIndexer.ChapterMeta chapter = indexed.chapters.get(i);
            offsets[i] = chapter.offset;
            // 缓存是 UTF-16LE：定位必须用 cacheBytes；byteSize 是 UTF-8，只喂 Section 进度权重。
            lengths[i] = chapter.cacheBytes;
            meta.add(new Section(chapter.title, chapter.chapterKey, chapter.spineIndex,
                    chapter.sourceStart, chapter.charCount, chapter.byteSize));
        }
        return finishOpen(indexed.title, meta.toArray(new Section[0]), offsets, lengths,
                indexed.cacheFile, java.util.Collections.emptyList(), cacheDir, cacheKey);
    }

    /** MOBI 流式打开：与 openEpub 的转换循环同构，只新增、不改既有方法。 */
    private static LazyChapterBook openMobi(File file, String kind, File cacheDir, String cacheKey) throws Exception {
        // 复用 BookParser 的判定口径：AZW4（Print Replica）明确不支持，分流处必须前置拒绝，
        // 不得因流式分流绕过原有 DRM/AZW4 防护（DRM 仍由 Bridge.stream 的 nativeIsEncrypted 前置拒绝）。
        if ("azw4".equals(kind))
            throw new IOException("该格式暂不支持（支持 MOBI / PRC / AZW / AZW3；AZW4 请先转换）。");
        MobiChapterIndexer.Result indexed = MobiChapterIndexer.index(file, cacheDir);
        List<Section> meta = new ArrayList<Section>(indexed.chapters.size());
        long[] offsets = new long[indexed.chapters.size()];
        int[] lengths = new int[indexed.chapters.size()];
        for (int i = 0; i < indexed.chapters.size(); i++) {
            MobiChapterIndexer.ChapterMeta chapter = indexed.chapters.get(i);
            offsets[i] = chapter.offset;
            // 缓存是 UTF-16LE：定位必须用 cacheBytes；byteSize 是 UTF-8，只喂 Section 进度权重。
            lengths[i] = chapter.cacheBytes;
            meta.add(new Section(chapter.title, chapter.chapterKey, chapter.spineIndex,
                    chapter.sourceStart, chapter.charCount, chapter.byteSize));
        }
        return finishOpen(indexed.title, meta.toArray(new Section[0]), offsets, lengths,
                indexed.cacheFile, indexed.toc, cacheDir, cacheKey);
    }

    public String title() { return title; }
    public int size() { return sections.length; }
    public Section meta(int index) { return sections[index]; }
    /** 供 SourceOffset 查表。最后一项是全书长度，不作为可阅读章节。 */
    long charStart(int index) { return charStarts[index]; }
    /** 全书原文的 UTF-16 码元数，供页码估算和定位边界使用。 */
    public long totalChars() { return charStarts[sections.length]; }
    public List<MobiChapters.TocEntry> toc() { return toc; }

    public synchronized String load(int index) throws IOException {
        if (index < 0 || index >= sections.length) throw new IndexOutOfBoundsException("章节序号无效");
        String cached = loaded.get(index);
        if (cached != null) return cached;
        byte[] bytes = new byte[byteLengths[index]];
        synchronized (reader) {
            reader.seek(offsets[index]);
            reader.readFully(bytes);
        }
        String text = new String(bytes, StandardCharsets.UTF_16LE);
        loaded.put(index, text);
        return text;
    }

    /**
     * 只读取该章前 maxChars 个字符（UTF-16 码元），不整章解码、不进入 LRU、不改缓存格式。
     * index 越界或 maxChars <= 0 返回 ""。
     */
    public String head(int index, int maxChars) {
        return excerpt(index, 0, maxChars);
    }

    /** 按章内 UTF-16 偏移取短摘录；核对旧书签时避免为几十个字符解码整章或挤占阅读缓存。 */
    synchronized String excerpt(int index, int start, int maxChars) {
        if (index < 0 || index >= sections.length || start < 0 || maxChars <= 0) return "";
        long skip = (long) start * 2L;
        if (skip >= byteLengths[index]) return "";
        int bytes = (int) Math.min(byteLengths[index] - skip, (long) maxChars * 2L);
        byte[] buf = new byte[bytes];
        try {
            synchronized (reader) {
                reader.seek(offsets[index] + skip);
                reader.readFully(buf);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("读取章节摘录失败", failure);
        }
        // 逐 2 字节按 UTF_16LE 拼 char。不能用 new String(buf, UTF_16LE)：它会把截断处
        // 的孤立高代理替换成 U+FFFD，那样就无法按规则丢弃末尾高代理（避免半个代理对）。
        char[] chars = new char[bytes / 2];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = (char) ((buf[2 * i] & 0xFF) | ((buf[2 * i + 1] & 0xFF) << 8));
        }
        int length = chars.length;
        if (length > 0 && chars[length - 1] >= '\uD800' && chars[length - 1] <= '\uDBFF') length--;
        return new String(chars, 0, length);
    }

    public synchronized void release(int index) { loaded.remove(index); }

    @Override public synchronized void close() {
        try { reader.close(); } catch (IOException ignored) { }
        if (!persistentCache && cacheFile.exists()) cacheFile.delete();
        loaded.clear();
    }
}
