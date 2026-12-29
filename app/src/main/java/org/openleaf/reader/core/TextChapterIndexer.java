package org.openleaf.reader.core;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 流式 TXT 章节索引：打开大书时不再把整本正文解码进内存。
 *
 * 逐行读取 → 判定标题 → 章节正文直接以 UTF-16LE 写入私有缓存文件，
 * 内存里只保留每章的元数据（标题、偏移、长度、字符数）。这解决了
 * LazyChapterBook.open() 调用 BookParser.parse() 时的全本建索引内存峰值。
 *
 * 分章与切分语义与 BookParser.parseTxt 保持一致：
 * - 标题判定复用 TextChapterHeadings.isHeading（含 isolated 前后空行判定）
 * - 每次解码及行片段有界，章节正文最多 MAX_CHAPTER_CHARS，避免切开代理对
 * - 编码检测复用 TextEncoding，与导入验证及全量解析一致
 */
public final class TextChapterIndexer {
    private TextChapterIndexer() { }

    /** 自定义正则单行匹配预算（毫秒）：在匹配执行路径中断灾难性回溯，0 表示不设预算。 */
    public static final long DEFAULT_RULE_MATCH_BUDGET_MS = 25L;

    /** 章节元数据：与 LazyChapterBook.Section 对应的纯数据。 */
    public static final class ChapterMeta {
        public final String title;
        public final String chapterKey;
        public final int spineIndex; // TXT 恒为 -1
        public final int sourceStart;
        public final int charCount;
        public final int byteSize;
        public final long offset;

        ChapterMeta(String title, String chapterKey, int sourceStart, int charCount, int byteSize, long offset) {
            this.title = title;
            this.chapterKey = chapterKey;
            this.spineIndex = -1;
            this.sourceStart = sourceStart;
            this.charCount = charCount;
            this.byteSize = byteSize;
            this.offset = offset;
        }
    }

    /** 索引结果：书名 + 章节元数据 + 缓存文件（二进制 UTF-16LE 正文）。 */
    public static final class Result {
        public final String title;
        public final List<ChapterMeta> chapters;
        public final File cacheFile;
        Result(String title, List<ChapterMeta> chapters, File cacheFile) {
            this.title = title; this.chapters = chapters; this.cacheFile = cacheFile;
        }
    }

    /**
     * 流式建立章节索引。caller 负责在 LazyChapterBook 关闭时删除 cacheFile。
     */
    public static Result index(File file, File cacheDir) throws Exception {
        return index(file, cacheDir, ChapterRule.conservative());
    }

    /**
     * 注入章节规则重建索引。rule 为 null 时按保守档处理；外围 guard、切分、缓存与锚点语义均不变，
     * 仅替换「哪些行算标题」这一处判定。
     */
    public static Result index(File file, File cacheDir, ChapterRule rule) throws Exception {
        return index(file, cacheDir, rule, null);
    }

    /**
     * P1-3 编码兜底：override 非 null 时跳过自动检测、按指定 Charset 解码；
     * override 为 null 时原路径逐字不变（AUTO 零回归）。
     */
    public static Result index(File file, File cacheDir, ChapterRule rule, Charset override) throws Exception {
        return index(file, cacheDir, rule, override, 0L);
    }

    /**
     * P1-3 CPU 防护：matchBudgetMs > 0 时给自定义正则的每行匹配加执行路径预算；
     * 传到判定入口的原始口径（rule 不含预算字段），不改变分章、缓存与锚点语义。
     */
    public static Result index(File file, File cacheDir, ChapterRule rule, Charset override,
                               long matchBudgetMs) throws Exception {
        checkCancelled();
        final ChapterRule effective = rule == null ? ChapterRule.conservative() : rule;
        if (file == null || !file.isFile() || !file.canRead()) throw new IOException("电子书文件不存在或不可读取");
        if (file.length() > BookParser.MAX_IMPORT_BYTES)
            throw new IOException("导入文件超过 " + BookParser.mib(BookParser.MAX_IMPORT_BYTES) + " 上限");
        if (cacheDir == null || (!cacheDir.isDirectory() && !cacheDir.mkdirs()))
            throw new IOException("无法创建章节缓存目录");

        // AUTO 完全走原 detectCharset；用户强制时直接采用 override
        Charset charset = override != null ? override : detectCharset(file);
        File cache = File.createTempFile("openleaf-txt-idx-", ".bin", cacheDir);
        List<ChapterMeta> chapters = new ArrayList<>();
        String bookTitle = fileTitle(file);

        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(cache), 65536)) {
            scan(file, charset, out, chapters, bookTitle, effective, override != null, matchBudgetMs);
            out.flush();
        } catch (Exception failure) {
            if (cache.exists()) cache.delete();
            throw failure;
        }
        if (chapters.isEmpty()) { cache.delete(); throw new IOException("电子书内容为空"); }
        return new Result(bookTitle, chapters, cache);
    }

    /** Shared with import validation and eager parsing. */
    private static Charset detectCharset(File file) throws IOException {
        return TextEncoding.detect(file, null).charset;
    }

    private static void validateDecodable(File file, Charset charset) throws IOException {
        char[] buffer = new char[16384];
        try (Reader reader = new InputStreamReader(new FileInputStream(file), charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT))) {
            do { checkCancelled(); } while (reader.read(buffer) != -1);
        }
    }

    /**
     * 逐行扫描：即时判定标题、累积章节正文并流式写出。
     * forced=false 沿用 0.27.0 的 skip 逻辑；forced=true 时 skip 由文件实际 BOM 决定，
     * 修掉"用户强制 UTF-16 但文件无 BOM 时无条件 skip=2 丢前 2 字节"的坑。
     */
    // A bounded sample distinguishes novel chapters from compact numbered lists.
    private static boolean hasNumberedChapterRun(File file, Charset charset, int skip) throws IOException {
        try (InputStream raw = new FileInputStream(file)) {
            for (int i = 0; i < skip; i++) if (raw.read() < 0) return false;
            try (Reader reader = new java.io.BufferedReader(new InputStreamReader(raw, charset))) {
                StringBuilder line = new StringBuilder(121);
                boolean blankBefore = true, afterCr = false;
                char fence = 0;
                int fenceWidth = 0;
                int previous = 0, previousStart = 0, run = 0, start = 0;
                for (int offset = 0; offset < 131072; offset++) {
                    if ((offset & 8191) == 0) checkCancelled();
                    int ch = reader.read();
                    if (ch < 0) break;
                    if (afterCr && ch == '\n') { afterCr = false; start = offset + 1; continue; }
                    afterCr = ch == '\r';
                    if (ch != '\r' && ch != '\n') {
                        if (line.length() < 121) line.append((char) ch);
                        continue;
                    }
                    String heading = ChapterWriter.trim(line.toString());
                    char marker = heading.isEmpty() ? 0 : heading.charAt(0);
                    int markerWidth = 0, leading = 0;
                    while (leading < line.length() && leading < 4 && line.charAt(leading) == ' ') leading++;
                    boolean fenceIndent = leading < 4 && leading < line.length() && line.charAt(leading) == marker;
                    if (fenceIndent && (marker == '`' || marker == '~'))
                        while (markerWidth < heading.length() && heading.charAt(markerWidth) == marker) markerWidth++;
                    var candidate = fence == 0 && markerWidth < 3 && blankBefore && line.length() < 121
                            ? TextChapterHeadings.numberedChapterLine(heading) : null;
                    if (candidate != null) {
                        run = candidate.number == previous + 1 && start - previousStart >= 256 ? run + 1 : 1;
                        previous = candidate.number;
                        previousStart = start;
                        if (run == 3) return true;
                    }
                    if (markerWidth >= 3) {
                        if (fence == 0) { fence = marker; fenceWidth = markerWidth; }
                        else if (marker == fence && markerWidth >= fenceWidth && markerWidth == heading.length()) fence = 0;
                    }
                    blankBefore = heading.isEmpty() && line.length() < 121;
                    line.setLength(0);
                    start = offset + 1;
                }
                return false;
            }
        }
    }

    private static void scan(File file, Charset charset, OutputStream out,
                             List<ChapterMeta> chapters, String bookTitle, ChapterRule rule,
                             boolean forced, long matchBudgetMs) throws IOException {
        int skip = bomSkip(file, forced, charset);
        boolean autoNumbered = (rule.mode() == ChapterRule.Mode.CONSERVATIVE || rule.mode() == ChapterRule.Mode.STANDARD
                || rule.mode() == ChapterRule.Mode.LOOSE || rule.mode() == ChapterRule.Mode.COMBO)
                && hasNumberedChapterRun(file, charset, skip);
        try (InputStream raw = new FileInputStream(file)) {
            for (int i = 0; i < skip; i++) if (raw.read() < 0) throw new IOException("TXT 编码标记不完整");
            try (Reader reader = new InputStreamReader(raw, charset)) {
                ChapterWriter writer = new ChapterWriter(out, chapters, bookTitle, rule, matchBudgetMs, autoNumbered);
                char[] buffer = new char[16384];
                StringBuilder line = new StringBuilder(8192);
                int sourceOffset = 0, lineStart = 0;
                boolean afterCr = false, longLine = false;
                int count;
                while ((count = reader.read(buffer)) != -1) {
                    checkCancelled();
                    for (int i = 0; i < count; i++) {
                        char value = buffer[i];
                        if (afterCr && value == '\n') { afterCr = false; continue; }
                        afterCr = false;
                        if (value == '\r' || value == '\n') {
                            if (longLine) writer.endLongLine(line.toString(), sourceOffset - line.length());
                            else writer.consume(line.toString(), lineStart);
                            line.setLength(0);
                            sourceOffset++;
                            lineStart = sourceOffset;
                            longLine = false;
                            afterCr = value == '\r';
                        } else {
                            line.append(value);
                            sourceOffset++;
                            if (line.length() == 8192) {
                                if (longLine) writer.appendLongLine(line.toString(), sourceOffset - line.length());
                                else writer.beginLongLine(line.toString(), lineStart);
                                line.setLength(0);
                                longLine = true;
                            }
                        }
                    }
                }
                if (longLine) writer.endLongLine(line.toString(), sourceOffset - line.length());
                else if (line.length() != 0) writer.consume(line.toString(), lineStart);
                checkCancelled();
                writer.finish();
            }
        }
    }

    /**
     * BOM 跳过字节数，与 scan 的原有逻辑逐字一致。readSample 复用它，确保预览与全量索引
     * 使用完全相同的解码口径（同一 charset + 同一 BOM 处理）。
     */
    private static int bomSkip(File file, boolean forced, Charset charset) throws IOException {
        int skip = 0;
        if (forced || charset == StandardCharsets.UTF_16LE || charset == StandardCharsets.UTF_16BE) {
            byte[] head = new byte[3];
            int headLength = 0;
            try (InputStream in = new FileInputStream(file)) {
                int n;
                while (headLength < head.length
                        && (n = in.read(head, headLength, head.length - headLength)) > 0) headLength += n;
            }
            boolean utf8Bom = headLength >= 3 && (head[0] & 255) == 0xEF
                    && (head[1] & 255) == 0xBB && (head[2] & 255) == 0xBF;
            boolean utf16Bom = headLength >= 2 && (((head[0] & 255) == 0xFF && (head[1] & 255) == 0xFE)
                    || ((head[0] & 255) == 0xFE && (head[1] & 255) == 0xFF));
            if (utf8Bom) skip = 3;
            else if (utf16Bom) skip = 2;
            else skip = 0; // 用户强制编码且无 BOM：从头按 charset 解码，绝不丢字节
        } else if (charset == StandardCharsets.UTF_16LE || charset == StandardCharsets.UTF_16BE) skip = 2;
        else if (charset == StandardCharsets.UTF_8) {
            byte[] head = new byte[3];
            try (InputStream in = new FileInputStream(file)) { in.read(head); }
            if ((head[0] & 255) == 0xEF && (head[1] & 255) == 0xBB && (head[2] & 255) == 0xBF) skip = 3;
        }
        return skip;
    }

    /**
     * P1-3 预览同源：按与 index() 相同的 charset 检测/BOM 处理从源文件解码前 maxChars 个字符，
     * 不建索引、不落缓存、不改变任何索引语义。UI 用它替换「旧索引缓存 head」作为样本。
     */
    public static String readSample(File file, Charset override, int maxChars) throws IOException {
        checkCancelled();
        if (file == null || !file.isFile() || !file.canRead() || maxChars <= 0) return "";
        Charset charset = override != null ? override : detectCharset(file);
        int skip = bomSkip(file, override != null, charset);
        StringBuilder sample = new StringBuilder(Math.min(maxChars, 8192));
        try (InputStream raw = new FileInputStream(file)) {
            for (int i = 0; i < skip; i++) if (raw.read() < 0) return sample.toString();
            try (Reader reader = new InputStreamReader(raw, charset)) {
                char[] buffer = new char[Math.min(maxChars, 8192)];
                int read;
                while (sample.length() < maxChars) {
                    checkCancelled();
                    read = reader.read(buffer, 0, Math.min(buffer.length, maxChars - sample.length()));
                    if (read <= 0) break;
                    sample.append(buffer, 0, read);
                }
            }
        }
        return sample.toString();
    }

    private static void checkCancelled() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("chapter scan cancelled");
    }

    /** 章节写出器：有界缓冲（单章超过上限即切分），标题处结算上一章。 */
    private static final class ChapterWriter {
        private final OutputStream out;
        private final List<ChapterMeta> chapters;
        private final ChapterRule rule;
        private final StringBuilder content = new StringBuilder(BookParser.MAX_CHAPTER_CHARS + 256);
        private final byte[] writeBuf = new byte[16384];
        private long writtenBytes;
        private String chapterTitle;
        private int chapterSourceStart;
        private boolean previousBlank = true;
        private String pendingLine;      // Only one bounded logical line is retained for isolated headings.
        private boolean pendingBlank, pendingBeforeBlank;
        private int pendingStart;
        private char longMarker;
        private int longMarkerWidth;
        private boolean longMarkerEnded, longOtherContent;
        private char fence, fenceMarker;
        private int fenceWidth;
        private final long matchBudgetMs;
        private TextChapterHeadings.NumberedTitle previousNumbered;
        private int previousHeadingStart;
        private String previousHeadingKey;
        private boolean bodySinceHeading;
        private static final int ADJACENT_HEADING_LIMIT = 256;

        private final boolean autoNumbered;

        ChapterWriter(OutputStream out, List<ChapterMeta> chapters, String bookTitle, ChapterRule rule,
                      long matchBudgetMs, boolean autoNumbered) {
            this.out = out; this.chapters = chapters; this.chapterTitle = bookTitle; this.rule = rule;
            this.matchBudgetMs = matchBudgetMs;
            this.autoNumbered = autoNumbered;
        }

        void consume(String line, int sourceStart) throws IOException {
            boolean currentBlank = isBlank(line);
            if (pendingLine != null) {
                process(pendingLine, pendingBeforeBlank, currentBlank, pendingStart);
                previousBlank = pendingBlank;
            }
            pendingBeforeBlank = previousBlank;
            pendingLine = line;
            pendingBlank = currentBlank;
            pendingStart = sourceStart;
        }

        void beginLongLine(String first, int sourceStart) throws IOException {
            // A line longer than the heading budget is body text. Never retain it for readLine().
            if (pendingLine != null) {
                process(pendingLine, pendingBeforeBlank, false, pendingStart);
                pendingLine = null;
            }
            previousBlank = false;
            bodySinceHeading = true;
            longMarker = 0;
            longMarkerWidth = 0;
            int leading = 0;
            while (leading < 4 && first.charAt(leading) == ' ') leading++;
            longMarkerEnded = false;
            longOtherContent = leading >= 4 || (first.charAt(leading) != '`' && first.charAt(leading) != '~');
            appendLongLine(first, sourceStart);
        }

        void appendLongLine(String part, int sourceStart) throws IOException {
            // Retain enough fence state to keep headings after very long fenced lines correct.
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (longOtherContent) continue;
                if (longMarker == 0) {
                    if (isWs(c)) continue;
                    if (c == '`' || c == '~') { longMarker = c; longMarkerWidth = 1; }
                    else longOtherContent = true;
                } else if (!longMarkerEnded && c == longMarker) longMarkerWidth++;
                else {
                    longMarkerEnded = true;
                    if (!isWs(c)) longOtherContent = true;
                }
            }
            append(part, sourceStart);
        }

        void endLongLine(String last, int sourceStart) throws IOException {
            appendLongLine(last, sourceStart);
            append("\n", sourceStart + last.length());
            if (longMarkerWidth >= 3) {
                if (fence == 0) { fence = longMarker; fenceMarker = longMarker; fenceWidth = longMarkerWidth; }
                else if (longMarker == fenceMarker && longMarkerWidth >= fenceWidth && !longOtherContent) fence = 0;
            }
        }

        void finish() throws IOException {
            if (pendingLine != null) process(pendingLine, pendingBeforeBlank, true, pendingStart);
            flushChapter();
        }

        private void process(String line, boolean beforeBlank, boolean afterBlank, int sourceStart) throws IOException {
            String heading = trim(line);
            char marker = heading.isEmpty() ? 0 : heading.charAt(0);
            int markerWidth = 0;
            // A Markdown fence may be indented by at most three ASCII spaces.
            int leading = 0;
            while (leading < line.length() && leading < 4 && line.charAt(leading) == ' ') leading++;
            boolean fenceIndent = leading < 4 && leading < line.length() && line.charAt(leading) == marker;
            if (fenceIndent && (marker == '`' || marker == '~'))
                while (markerWidth < heading.length() && heading.charAt(markerWidth) == marker) markerWidth++;
            boolean eligible = fence == 0 && markerWidth < 3 && heading.length() <= 512;
            boolean isHeading = eligible && rule.isHeading(heading, beforeBlank && afterBlank, matchBudgetMs);
            var profiled = autoNumbered && eligible && beforeBlank ? TextChapterHeadings.numberedChapterLine(heading) : null;
            boolean profileMatch = profiled != null && (previousNumbered == null ||
                    (profiled.number >= previousNumbered.number && sourceStart - previousHeadingStart >= 256));
            if (profileMatch) isHeading = true;
            TextChapterHeadings.NumberedTitle numbered = profiled != null ? profiled : eligible
                    && (isHeading || (beforeBlank && previousNumbered != null))
                    ? TextChapterHeadings.numberedTitle(heading) : null;
            boolean same = numbered != null && previousNumbered != null
                    && numbered.number == previousNumbered.number && numbered.title.equals(previousNumbered.title);
            String headingKey = TextChapterHeadings.canonicalHeadingKey(heading);
            boolean sameHeading = headingKey != null && headingKey.equals(previousHeadingKey);
            boolean adjacentDuplicate = !bodySinceHeading
                    && sourceStart - previousHeadingStart <= ADJACENT_HEADING_LIMIT;
            boolean duplicate = same && ((profiled != null && isHeading) || adjacentDuplicate)
                    || sameHeading && adjacentDuplicate;
            // An accepted heading, intervening body, a preceding blank and a consecutive number
            // are required before splitting on a weaker, non-isolated numeric title.
            if (!isHeading && beforeBlank && bodySinceHeading && rule.mode() == ChapterRule.Mode.CONSERVATIVE
                    && numbered != null && previousNumbered != null
                    && numbered.number == previousNumbered.number + 1) isHeading = true;
            if (markerWidth >= 3) {
                if (fence == 0) { fence = marker; fenceMarker = marker; fenceWidth = markerWidth; }
                else if (marker == fenceMarker && markerWidth >= fenceWidth && markerWidth == heading.length()) fence = 0;
            }
            if (isHeading && !duplicate) {
                flushChapter();
                chapterTitle = heading.isEmpty() ? "第" + (chapters.size() + 1) + "章" : bounded(heading);
                previousNumbered = numbered;
                previousHeadingStart = sourceStart;
                previousHeadingKey = headingKey;
                bodySinceHeading = false;
            } else if (!duplicate && !heading.isEmpty()) {
                bodySinceHeading = true;
            }
            // Duplicate headings remain in the text and at their original source offsets.
            append(line, sourceStart);
            append("\n", sourceStart + line.length());
        }

        private void append(String text, int sourceStart) throws IOException {
            int len = text.length();
            int pos = 0;
            while (pos < len) {
                int space = BookParser.MAX_CHAPTER_CHARS - content.length();
                if (space <= 0) {
                    int cut = BookParser.MAX_CHAPTER_CHARS;
                    if (Character.isHighSurrogate(content.charAt(cut - 1)) && Character.isLowSurrogate(text.charAt(pos))) cut--;
                    flushPrefix(cut);
                    space = BookParser.MAX_CHAPTER_CHARS - content.length();
                }
                if (content.length() == 0) chapterSourceStart = sourceStart + pos;
                int take = Math.min(space, len - pos);
                content.append(text, pos, pos + take);
                pos += take;
            }
        }

        private void flushChapter() throws IOException { flushPrefix(content.length()); }

        private void flushPrefix(int count) throws IOException {
            if (count == 0) return;
            checkCancelled();
            if (chapters.size() >= BookParser.MAX_TEXT_CHAPTERS)
                throw new IOException("电子书章节数超过 " + BookParser.MAX_TEXT_CHAPTERS + " 上限");
            long offset = writtenBytes;
            int byteSize = count * 2;
            int pos = 0;
            while (pos < count) {
                int chunk = Math.min(count - pos, writeBuf.length / 2);
                for (int i = 0; i < chunk; i++) {
                    char c = content.charAt(pos + i);
                    writeBuf[i * 2] = (byte) (c & 0xFF);
                    writeBuf[i * 2 + 1] = (byte) ((c >>> 8) & 0xFF);
                }
                out.write(writeBuf, 0, chunk * 2);
                pos += chunk;
            }
            writtenBytes += byteSize;
            chapters.add(new ChapterMeta(chapterTitle, "src:" + chapterSourceStart, chapterSourceStart,
                    count, byteSize, offset));
            content.delete(0, count);
            chapterSourceStart += count;
        }
        private static boolean isBlank(String line) { return trim(line).isEmpty(); }
        private static String trim(String s) {
            int a = 0, b = s.length();
            while (a < b && isWs(s.charAt(a))) a++;
            while (b > a && isWs(s.charAt(b - 1))) b--;
            return s.substring(a, b);
        }
        private static String rightTrimLeft(String s) { return trim(s); }
        private static boolean isWs(char c) {
            return Character.isWhitespace(c) || c == '\u00a0' || c == '\ufeff';
        }
        private static String bounded(String s) {
            String value = s.replaceAll("\\s+", " ");
            return value.length() <= 200 ? value : value.substring(0, 199) + "…";
        }
    }

    private static String fileTitle(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        String title = dot > 0 ? name.substring(0, dot) : name;
        return title.isEmpty() ? "未命名电子书" : title;
    }
}
