package org.openleaf.reader.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.RandomAccessFile;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/** Dependency-free, synchronous TXT/EPUB importer; call on a worker thread, not the UI thread. */
public final class BookParser {
    /** 单文件导入上限 512 MiB（>500MB）；TXT/MD 同步提升，导入校验改走流式路径避免 OOM。 */
    public static final long MAX_IMPORT_BYTES = 512L * 1024 * 1024;
    public static final long MAX_TXT_BYTES = 512L * 1024 * 1024;
    /** TXT 全量校验阈值：较大的多章节书改走流式校验，控制低内存设备的导入峰值。 */
    private static final long MAX_TXT_FULL_VALIDATE_BYTES = 4L * 1024 * 1024;
    /** EPUB 全 ZIP 展开预算与重复引用预算分开，均 512 MiB。 */
    public static final long MAX_EPUB_EXPANDED_BYTES = 512L * 1024 * 1024;
    public static final long MAX_EPUB_REFERENCED_BYTES = 512L * 1024 * 1024;
    /** ZIP verification is streaming; large fonts/images do not allocate their expanded size. */
    public static final long MAX_EPUB_ENTRY_BYTES = 128L * 1024 * 1024;
    /** XML/display reads have a separate heap budget. */
    public static final long MAX_EPUB_READ_BYTES = 32L * 1024 * 1024;
    /** Preserve the original HTML recovery amplification guard independently of ZIP budgets. */
    private static final long MAX_EPUB_RECOVERED_CHARS = 48L * 1024 * 1024;
    /** TXT/MD keep a complete, but bounded, table of contents. */
    public static final int MAX_TEXT_CHAPTERS = 50000;
    /** EPUB keeps a complete spine and output chapter list within a smaller metadata budget. */
    public static final int MAX_EPUB_CHAPTERS = 20000;
    /** Keep the pre-existing MOBI segment limit independent from text and EPUB policy. */
    public static final int MAX_MOBI_CHAPTERS = 10000;
    /** Backward-compatible text cap; new format-specific code should use the explicit constants. */
    public static final int MAX_CHAPTERS = MAX_TEXT_CHAPTERS;
    public static final int MAX_CHAPTER_CHARS = 20000;
    public static final int MAX_ZIP_ENTRIES = 30000;

    /** 人类可读的 MiB 文案，避免错误提示写死数字。 */
    public static String mib(long bytes) { return (bytes / (1024L * 1024L)) + "MB"; }

    private static final Pattern CHINESE_HEADING = Pattern.compile(
            "^(?:第[零〇一二三四五六七八九十百千万两0-9０-９]+[章节回卷部篇集][\\s　:：、.．—-]*.{0,60}"
            + "|(?:序章|序言|楔子|引子|前言|后记|尾声|终章|番外)(?:[\\s　:：、.．—-].{0,60})?)$");
    private static final Pattern XML_ENCODING = Pattern.compile(
            "^\\s*<\\?xml\\s+[^?]*encoding\\s*=\\s*['\"]([^'\"]+)['\"]", Pattern.CASE_INSENSITIVE);
    private static final Pattern DECLARATION = Pattern.compile("<!\\s*(?:DOCTYPE|ENTITY)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SIMPLE_HTML_DOCTYPE = Pattern.compile("<!DOCTYPE\\s+html\\s*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern STANDARD_XHTML_DOCTYPE = Pattern.compile(
            "<!DOCTYPE\\s+html\\s+(?:(?:PUBLIC\\s+(['\"])-//W3C//DTD XHTML (?:1\\.0 (?:Strict|Transitional|Frameset)|1\\.1)//EN\\1\\s+)|SYSTEM\\s+)"
            + "(['\"])https?://www\\.w3\\.org/TR/(?:xhtml1/DTD/xhtml1-(?:strict|transitional|frameset)|xhtml11/DTD/xhtml11)\\.dtd\\2\\s*>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern STANDARD_NCX_DOCTYPE = Pattern.compile(
            "<!DOCTYPE\\s+ncx\\s+(?:(?:PUBLIC\\s+(['\"])-//NISO//DTD ncx 2005-1//EN\\1\\s+)|SYSTEM\\s+)"
            + "(['\"])https?://www\\.daisy\\.org/z3986/2005/ncx-2005-1\\.dtd\\2\\s*>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HTML_ENTITY = Pattern.compile("&([A-Za-z][A-Za-z0-9]+);");
    private static final Set<String> HTML_VOID = new HashSet<String>();
    static {
        Collections.addAll(HTML_VOID, "area", "base", "br", "col", "embed", "hr", "img", "input",
                "link", "meta", "param", "source", "track", "wbr");
    }
    private static final Map<String, String> ENTITIES = htmlEntities();

    private BookParser() { }

    /**
     * MOBI 解码注入点：core 保持纯 JVM，Android 层（{@code MobiNative.Bridge}）注入 native 实现。
     * core-tests 不注入时，MOBI 分支给出 §6 降级文案，不引用任何 Android / JNI 类型。
     */
    public interface MobiDecoder {
        /** 完整解析（加密文档应抛 IOException 且消息为「这本书受 DRM 保护，本应用不提供解密，已停止导入。」）。 */
        BookContent read(File file) throws Exception;
        /** 只校验并取书名，不解析正文。 */
        String validate(File file) throws Exception;

        /**
         * 流式解析：逐段切章后交给 sink，不在内存聚合全书章节列表。
         *
         * <p>default 实现回退到 read()+sink.accept，保证既有实现（含 core-tests 的 Fake）
         * 源码/二进制兼容；真正去聚合由 Android 层 {@code MobiNative.Bridge} 覆写实现。</p>
         *
         * <p>sink 的 spineIndex 参数对 MOBI 恒为 -1，章节 key 一律 "chapter:&lt;ordinal&gt;"。</p>
         */
        default void stream(File file, ChapterSink sink) throws Exception {
            BookContent content = read(file);
            for (Chapter chapter : content.chapters) {
                sink.accept(chapter.title, chapter.text, chapter.spineIndex);
            }
        }

        /** 可选同时回传原书目录映射；默认回退到 {@link #stream(File, ChapterSink)}，不破坏既有实现。 */
        default void stream(File file, ChapterSink sink, List<MobiChapters.TocEntry> tocOut) throws Exception {
            stream(file, sink);
        }
    }

    /**
     * EPUB 流式消费回调：由 {@link #indexEpub(File, ChapterSink)} 按 spine 顺序驱动。
     * 只透传切分后的源数据（标题、正文、spineIndex）；缓存编码与元数据由实现方负责。
     */
    public interface ChapterSink {
        void accept(String title, String text, int spineIndex) throws IOException;
    }

    private static volatile MobiDecoder mobiDecoder;

    public static void setMobiDecoder(MobiDecoder decoder) { mobiDecoder = decoder; }

    private static MobiDecoder requireMobiDecoder() throws IOException {
        MobiDecoder decoder = mobiDecoder;
        if (decoder == null) {
            throw new IOException("本机缺少 MOBI 解析组件，暂时无法打开；可用 Calibre 转为 EPUB 后导入。");
        }
        return decoder;
    }

    /** MOBI / PRC / AZW / AZW3 走 native 桥；AZW4（Print Replica）明确不支持。 */
    private static boolean isMobiKind(String kind) {
        return "mobi".equals(kind) || "prc".equals(kind) || "azw".equals(kind) || "azw3".equals(kind)
                || "azw4".equals(kind);
    }

    private static void rejectAzW4(String kind) throws IOException {
        if ("azw4".equals(kind)) {
            throw new IOException("该格式暂不支持（支持 MOBI / PRC / AZW / AZW3；AZW4 请先转换）。");
        }
    }

    public static final class BookContent {
        public final String title;
        public final List<Chapter> chapters;

        public BookContent(String title, List<Chapter> chapters) {
            if (title == null || chapters == null) throw new NullPointerException();
            this.title = title;
            this.chapters = Collections.unmodifiableList(new ArrayList<Chapter>(chapters));
        }
    }

    public static final class Chapter {
        public final String title;
        public final String text;
        /** Zero-based EPUB spine index, or -1 when there is no EPUB spine. */
        public final int spineIndex;
        /** Original line-normalized source offset for TXT/MD; -1 otherwise. */
        public final int sourceStart;

        public Chapter(String title, String text) {
            this(title, text, -1);
        }

        private Chapter(String title, String text, int spineIndex) {
            this(title, text, spineIndex, -1);
        }

        private Chapter(String title, String text, int spineIndex, int sourceStart) {
            if (title == null || text == null) throw new NullPointerException();
            this.title = title;
            this.text = text;
            this.spineIndex = spineIndex;
            this.sourceStart = sourceStart;
        }
    }

    /** format accepts txt/epub, optionally prefixed by a dot; null/blank infers the extension. */
    public static BookContent parse(File file, String format) throws Exception {
        if (file == null || !file.isFile() || !file.canRead()) throw new IOException("电子书文件不存在或不可读取");
        if (file.length() > MAX_IMPORT_BYTES) throw new IOException("导入文件超过 " + mib(MAX_IMPORT_BYTES) + " 上限");
        String kind = format == null ? "" : format.trim().toLowerCase(Locale.ROOT);
        if (kind.isEmpty()) {
            int dot = file.getName().lastIndexOf('.');
            kind = dot < 0 ? "" : file.getName().substring(dot + 1).toLowerCase(Locale.ROOT);
        }
        if (kind.startsWith(".")) kind = kind.substring(1);
        if ("txt".equals(kind) || "md".equals(kind)) return parseTxt(file, false);
        if ("epub".equals(kind)) return parseEpub(file, null);
        if (isMobiKind(kind)) {
            rejectAzW4(kind);
            return requireMobiDecoder().read(file);
        }
        throw new IOException("不支持的电子书格式：" + kind);
    }

    /** Import-time validation without retaining a second copy of TXT chapter bodies.
     * The check callback may throw a runtime cancellation exception; it is never swallowed.
     * EPUB keeps the existing full validation, including archive and XML safety limits. */
    public static String validateForImport(File file, String format, Runnable check) throws IOException {
        checkpoint(check);
        if (file == null || !file.isFile() || !file.canRead()) throw new IOException("电子书文件不存在或不可读取");
        if (file.length() > MAX_IMPORT_BYTES) throw new IOException("导入文件超过 " + mib(MAX_IMPORT_BYTES) + " 上限");
        String kind = format == null ? "" : format.trim().toLowerCase(Locale.ROOT);
        if (kind.isEmpty()) {
            int dot = file.getName().lastIndexOf('.');
            kind = dot < 0 ? "" : file.getName().substring(dot + 1).toLowerCase(Locale.ROOT);
        }
        if (kind.startsWith(".")) kind = kind.substring(1);
        if ("txt".equals(kind) || "md".equals(kind)) {
            validateText(file, check);
            checkpoint(check);
            return fileTitle(file);
        }
        if (isMobiKind(kind)) {
            rejectAzW4(kind);
            String title;
            try {
                title = requireMobiDecoder().validate(file);
            } catch (IOException | RuntimeException error) {
                throw error;
            } catch (Exception error) {
                throw new IOException(error.getMessage(), error);
            }
            checkpoint(check);
            return title == null || title.trim().isEmpty() ? fileTitle(file) : title.trim();
        }
        if (!"epub".equals(kind)) throw new IOException("不支持的电子书格式：" + kind);
        try {
            // 轻量路径：只做 ZIP 安全校验 + container/OPF 元数据，不构建整本章节列表，
            // 避免 500MB EPUB 在导入校验阶段把正文堆进内存。
            String title = validateEpubMeta(file, check);
            checkpoint(check);
            return title;
        } catch (IOException error) {
            throw error;
        } catch (RuntimeException error) {
            throw error;
        } catch (Exception error) {
            throw new IOException(error.getMessage(), error);
        }
    }

    /** 只检查 EPUB 容器安全与 OPF 元数据，返回标题；不解析正文，适合大文件导入校验。 */
    private static String validateEpubMeta(File file, Runnable check) throws Exception {
        try (Archive archive = new Archive(file, check)) {
            checkEncryption(archive);
            ContainerHandler container = new ContainerHandler();
            parseXml(archive.read("META-INF/container.xml"), container, "META-INF/container.xml");
            if (container.rootfile == null) throw new IOException("EPUB container.xml 缺少 OPF 路径");
            String opfPath = resolvePath("", container.rootfile);
            PackageHandler opf = new PackageHandler();
            parseXml(archive.read(opfPath), opf, opfPath);
            recoverSpine(archive, opf, opfPath);
            if (opf.spine.isEmpty()) throw new IOException("EPUB 缺少阅读顺序 spine");
            for (String id : opf.spine) {
                checkpoint(check);
                Item item = opf.manifest.get(id);
                if (item == null) throw new IOException("EPUB spine 引用了缺失的 manifest 项：" + id);
                if (!isHtmlType(item.mediaType))
                    throw new IOException("EPUB spine 含不支持的正文类型：" + item.mediaType);
            }
            String title = trimWhitespace(opf.title.toString());
            return title.isEmpty() ? fileTitle(file) : boundedTitle(title);
        }
    }

    private static void checkpoint(Runnable check) {
        if (check != null) check.run();
    }

    private static void validateText(File file, Runnable check) throws IOException {
        if (file.length() > MAX_TXT_BYTES) throw new IOException("TXT 文件超过 " + mib(MAX_TXT_BYTES) + " 上限");
        // 大 TXT 若沿用全量解码，512MiB 文本会在 StringBuilder 中放大为约 1GiB 堆，
        // Android 导入阶段必然 OOM；超过阈值改走流式校验，只保留有界章节窗口。
        if (file.length() > MAX_TXT_FULL_VALIDATE_BYTES) {
            validateTextStream(file, check);
            return;
        }
        TextEncoding.Detection encoding = TextEncoding.detect(file, check);
        StringBuilder text = decodeTextForValidation(file, encoding, check);
        // Work on source ranges, not substring copies or Chapter objects. This deliberately
        // retains one decoded buffer: reader offsets and chapter-count limits remain identical.
        int position = 0, chapterStart = 0, count = 0;
        boolean previousBlank = true;
        char fence = 0;
        int fenceWidth = 0;
        while (position < text.length()) {
            checkpoint(check);
            int end = position;
            while (end < text.length() && text.charAt(end) != '\n') {
                if ((end & 16383) == 0) checkpoint(check);
                end++;
            }
            int left = position, right = end;
            while (left < right && isWhitespace(text.charAt(left))) left++;
            while (right > left && isWhitespace(text.charAt(right - 1))) right--;
            boolean isolated = previousBlank;
            for (int next = end + 1; isolated && next < text.length() && text.charAt(next) != '\n'; next++) {
                if ((next & 16383) == 0) checkpoint(check);
                if (!isWhitespace(text.charAt(next))) isolated = false;
            }
            char marker = left == right ? 0 : text.charAt(left);
            int markerWidth = 0;
            if (marker == '`' || marker == '~') {
                while (left + markerWidth < right && text.charAt(left + markerWidth) == marker) markerWidth++;
            }
            boolean heading = fence == 0 && markerWidth < 3 && right - left <= 512
                    && TextChapterHeadings.isHeading(text.substring(left, right), isolated);
            if (markerWidth >= 3) {
                if (fence == 0) { fence = marker; fenceWidth = markerWidth; }
                else if (marker == fence && markerWidth >= fenceWidth && markerWidth == right - left) fence = 0;
            }
            if (heading) {
                count = countTextChunks(text, chapterStart, position, count, check);
                chapterStart = position;
            }
            previousBlank = left == right;
            position = end + 1;
        }
        count = countTextChunks(text, chapterStart, text.length(), count, check);
        if (count == 0) throw new IOException("电子书内容为空");
    }

    private static StringBuilder decodeTextForValidation(File file, TextEncoding.Detection encoding, Runnable check)
            throws IOException {
        final int skip = encoding.skip;
        final TextTolerancePolicy policy = SparseByteTolerance.DEFAULT;
        // 大文件只采样开头；所有编码统一用 REPLACE 处理正文中的零星坏字节，
        // 再按相同稀疏比例校验，避免尾部不完整 UTF-8 抛出 “Input length = 1”。
        final boolean fullTolerant = true;
        final java.nio.charset.CharsetDecoder decoder = fullTolerant
                ? encoding.charset.newDecoder()
                        .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE)
                : encoding.decoder();
        int capacity = (int) Math.min(MAX_TXT_BYTES, Math.max(16, file.length()));
        StringBuilder text = new StringBuilder(capacity);
        long totalChars = 0L;
        long replacements = 0L;
        long unexpectedControls = 0L;
        try (InputStream raw = new FileInputStream(file)) {
            for (int i = 0; i < skip; i++) if (raw.read() < 0) throw new IOException("TXT 编码标记不完整");
            // Bound actual bytes as well as reported length, including files changed during validation.
            InputStream limited = new java.io.FilterInputStream(raw) {
                private long total = skip;
                private void used(int n) throws IOException {
                    checkpoint(check);
                    if (n > 0 && (total += n) > MAX_TXT_BYTES) throw new IOException("TXT 文件超过 " + mib(MAX_TXT_BYTES) + " 上限");
                }
                @Override public int read() throws IOException { int n = super.read(); used(n < 0 ? 0 : 1); return n; }
                @Override public int read(byte[] b, int off, int len) throws IOException {
                    int n = in.read(b, off, len); used(n); return n;
                }
            };
            try (Reader reader = new InputStreamReader(limited, decoder)) {
                char[] buffer = new char[16384];
                int n;
                boolean cr = false;
                while ((n = reader.read(buffer)) != -1) {
                    checkpoint(check);
                    for (int i = 0; i < n; i++) {
                        char c = buffer[i];
                        if (fullTolerant) {
                            totalChars++;
                            if (c == '\uFFFD') {
                                replacements++;
                                if (replacements > policy.maxReplacements()) {
                                    throw new IOException("TXT 无法按 " + encoding.charset.name() + " 解码：损坏字符超过容错上限");
                                }
                            } else if (c < 0x20 && c != '\n' && c != '\r' && c != '\t' && c != '\f') {
                                unexpectedControls++;
                            }
                        }
                        if (cr && c == '\n') { cr = false; continue; }
                        cr = c == '\r';
                        text.append(cr ? '\n' : c);
                    }
                }
            }
        }
        if (fullTolerant && replacements > 0L) {
            if (!policy.tolerate(totalChars, replacements, unexpectedControls)) {
                throw new IOException("TXT 无法按 " + encoding.charset.name() + " 解码：损坏字符比例过高");
            }
            System.err.println("OpenLeaf: TXT 校验使用 " + encoding.charset.name() + " 容错解码，替换 " + replacements + " 处损坏字符");
        }
        return text;
    }

    /**
     * 大文件流式 TXT 校验：逐块解码、逐行推进有界章节窗口，不保留整本解码文本。
     * 章节切分与上限判断复用 countTextChunks 的同一套逻辑，保持与小文件精确校验一致的语义。
     */
    private static void validateTextStream(File file, Runnable check) throws IOException {
        streamTextChapters(file, TextEncoding.detect(file, check), SparseByteTolerance.DEFAULT, check);
    }

    /** 流式解码并逐行累计章节数；fence 状态与 parseTxt / validateText 保持一致。 */
    static void streamTextChapters(File file, TextEncoding.Detection encoding,
                                   TextTolerancePolicy tolerance, Runnable check) throws IOException {
        final int skip = encoding.skip;
        final TextTolerancePolicy policy = tolerance == null ? SparseByteTolerance.DEFAULT : tolerance;
        // 自动检测对大文件只抽样开头；整本统一用 REPLACE 加稀疏损坏比例校验，
        // BOM 仍决定字符集，正文中的偶发截断字节不会直接让整本书无法导入。
        final boolean streamTolerant = true;
        final java.nio.charset.CharsetDecoder decoder = streamTolerant
                ? encoding.charset.newDecoder()
                        .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE)
                : encoding.decoder();
        long totalChars = 0L;
        long replacements = 0L;
        long unexpectedControls = 0L;
        ChunkCounter counter = new ChunkCounter();
        int[] fence = new int[2]; // [0]=fence marker, [1]=fence width
        try (InputStream raw = new FileInputStream(file)) {
            for (int i = 0; i < skip; i++) if (raw.read() < 0) throw new IOException("TXT 编码标记不完整");
            InputStream limited = new java.io.FilterInputStream(raw) {
                private long total = skip;
                private void used(int n) throws IOException {
                    checkpoint(check);
                    if (n > 0 && (total += n) > MAX_TXT_BYTES)
                        throw new IOException("TXT 文件超过 " + mib(MAX_TXT_BYTES) + " 上限");
                }
                @Override public int read() throws IOException { int n = super.read(); used(n < 0 ? 0 : 1); return n; }
                @Override public int read(byte[] b, int off, int len) throws IOException {
                    int n = in.read(b, off, len); used(n); return n;
                }
            };
            try (Reader reader = new InputStreamReader(limited, decoder)) {
                char[] buffer = new char[16384];
                // 行缓冲必须有界：超长单行（损坏/无换行文本）不可能是标题（标题上限 512 字符），
                // 达到上限后直接流式喂入章节窗口，避免把整行堆进内存。
                final int lineLimit = Math.max(512, MAX_CHAPTER_CHARS);
                StringBuilder line = new StringBuilder(256);
                boolean lineFlushed = false; // 本行已因过长直接入窗，只等换行收尾
                String pendingLine = null;
                boolean previousBlank = true; // 上上行是否全空白
                boolean pendingBlank = false; // 上一行是否全空白
                boolean cr = false;
                int n;
                while ((n = reader.read(buffer)) != -1) {
                    checkpoint(check);
                    totalChars += n;
                    for (int i = 0; i < n; i++) {
                        char c = buffer[i];
                        if (streamTolerant) {
                            if (c == '\uFFFD') {
                                if (++replacements > policy.maxReplacements()) {
                                    throw new IOException("TXT 流式校验发现过多损坏字符，无法按 " + encoding.charset.name() + " 解码");
                                }
                            } else if (c < 32 && c != '\n' && c != '\r' && c != '\t' && c != '\f') {
                                unexpectedControls++;
                            }
                        }
                        if (cr && c == '\n') { cr = false; continue; } // CRLF 只保留一个换行
                        cr = c == '\r';
                        if (cr) c = '\n';
                        if (c == '\n') {
                            if (lineFlushed) {
                                // 超长行整体已入窗，此处只回补其结尾换行
                                counter.append('\n', check);
                                previousBlank = false;
                                pendingBlank = false;
                                pendingLine = null;
                                lineFlushed = false;
                                line.setLength(0);
                                continue;
                            }
                            boolean currentBlank = isBlankLine(line);
                            if (pendingLine != null)
                                processValidationLine(pendingLine, previousBlank && currentBlank, counter, fence, check);
                            previousBlank = pendingBlank;
                            pendingLine = line.toString();
                            pendingBlank = currentBlank;
                            line.setLength(0);
                        } else if (lineFlushed) {
                            counter.append(c, check);
                        } else {
                            line.append(c);
                            if (line.length() > lineLimit) {
                                // 超长行不可能是标题：先结算上一行，再把已读内容流式入窗
                                if (pendingLine != null) {
                                    processValidationLine(pendingLine, previousBlank, counter, fence, check);
                                    pendingLine = null;
                                }
                                for (int j = 0; j < line.length(); j++) counter.append(line.charAt(j), check);
                                line.setLength(0);
                                lineFlushed = true;
                            }
                        }
                    }
                }
                if (lineFlushed) {
                    counter.append('\n', check);
                } else {
                    if (pendingLine != null) processValidationLine(pendingLine, previousBlank, counter, fence, check);
                    if (line.length() > 0) processValidationLine(line.toString(), pendingBlank, counter, fence, check);
                }
            }
        }
        if (streamTolerant && replacements > 0L) {
            if (!policy.tolerate(totalChars, replacements, unexpectedControls)) {
                throw new IOException("TXT 流式校验损坏字符比例超限，无法按 " + encoding.charset.name() + " 解码");
            }
            if (!encoding.tolerant) {
                System.err.println("OpenLeaf: TXT 流式校验使用 " + encoding.charset.name() + " 容错解码，替换 " + replacements + " 处损坏字符");
            }
        }
        counter.finish(check);
        if (counter.count() == 0) throw new IOException("电子书内容为空");
    }

    private static boolean isBlankLine(CharSequence line) {
        for (int i = 0; i < line.length(); i++) if (!isWhitespace(line.charAt(i))) return false;
        return true;
    }

    /** 与 validateText 的逐行判定同源：heading 处结算前一段，再把本行正文喂入窗口。 */
    private static void processValidationLine(String line, boolean isolated, ChunkCounter counter,
                                              int[] fence, Runnable check) throws IOException {
        int left = 0, right = line.length();
        while (left < right && isWhitespace(line.charAt(left))) left++;
        while (right > left && isWhitespace(line.charAt(right - 1))) right--;
        char marker = left == right ? 0 : line.charAt(left);
        int markerWidth = 0;
        if (marker == '`' || marker == '~') {
            while (left + markerWidth < right && line.charAt(left + markerWidth) == marker) markerWidth++;
        }
        boolean heading = fence[1] == 0 && markerWidth < 3 && right - left <= 512
                && TextChapterHeadings.isHeading(line.substring(left, right), isolated);
        if (markerWidth >= 3) {
            if (fence[1] == 0) { fence[0] = marker; fence[1] = markerWidth; }
            else if (marker == fence[0] && markerWidth >= fence[1] && markerWidth == right - left) fence[1] = 0;
        }
        if (heading) counter.finish(check);
        for (int i = 0; i < line.length(); i++) counter.append(line.charAt(i), check);
        counter.append('\n', check);
    }

    /** 有界章节窗口：按 MAX_CHAPTER_CHARS 增量结算，复用 countTextChunks 的计数语义。 */
    private static final class ChunkCounter {
        private final StringBuilder pending = new StringBuilder(MAX_CHAPTER_CHARS + 4096);
        private final int[] state = new int[1];
        private boolean skipLeading = true;

        void append(char c, Runnable check) throws IOException {
            if (skipLeading) {
                if (isWhitespace(c)) return;
                skipLeading = false;
            }
            pending.append(c);
            while (pending.length() > MAX_CHAPTER_CHARS + 1) {
                int end = countOneChunk(pending, 0, pending.length(), state, check);
                pending.delete(0, end);
            }
        }

        void finish(Runnable check) throws IOException {
            int count = countTextChunks(pending, 0, pending.length(), state[0], check);
            state[0] = count;
            pending.setLength(0);
            skipLeading = true;
        }

        int count() { return state[0]; }
    }

    private static int countTextChunks(CharSequence text, int start, int stop, int count, Runnable check)
            throws IOException {
        while (start < stop && isWhitespace(text.charAt(start))) { if ((start & 16383) == 0) checkpoint(check); start++; }
        while (stop > start && isWhitespace(text.charAt(stop - 1))) { if ((stop & 16383) == 0) checkpoint(check); stop--; }
        int[] state = {count};
        while (start < stop) start = countOneChunk(text, start, stop, state, check);
        return state[0];
    }

    /** 单次切块：返回下一块起点；state[0] 累计非空块数，供全量与流式校验共用同一套边界规则。 */
    private static int countOneChunk(CharSequence text, int start, int stop, int[] state, Runnable check)
            throws IOException {
        checkpoint(check);
        int end = Math.min(start + MAX_CHAPTER_CHARS, stop);
        if (end < stop) {
            int minimum = start + MAX_CHAPTER_CHARS / 2;
            int paragraph = -1, newline = -1, space = -1;
            for (int i = end - 1; i >= minimum; i--) {
                char c = text.charAt(i);
                if (c == '\n') {
                    if (newline < 0) newline = i;
                    if (i > minimum && text.charAt(i - 1) == '\n') { paragraph = i; break; }
                } else if (c == ' ' && space < 0) space = i;
            }
            if (paragraph >= 0) end = paragraph + 1;
            else if (newline >= 0) end = newline + 1;
            else if (space >= 0) end = space + 1;
            if (end > start && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        }
        boolean content = false;
        for (int i = start; i < end && !content; i++) content = !isWhitespace(text.charAt(i));
        if (content && ++state[0] > MAX_TEXT_CHAPTERS)
            throw new IOException("电子书章节数超过 " + MAX_TEXT_CHAPTERS + " 上限");
        return end;
    }

    /** 解码已读入内存的 TXT 字节：识别到的字符集保持权威，正文里的稀疏坏字节按统一策略处理。 */
    private static String decodeTextBytes(byte[] bytes, TextEncoding.Detection encoding,
                                          TextTolerancePolicy tolerance) throws IOException {
        TextTolerancePolicy policy = tolerance == null ? SparseByteTolerance.DEFAULT : tolerance;
        java.nio.charset.CharsetDecoder decoder = encoding.charset.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE);
        String text = decoder.decode(java.nio.ByteBuffer.wrap(bytes, encoding.skip, bytes.length - encoding.skip)).toString();
        long totalChars = text.length();
        long replacements = 0L;
        long unexpectedControls = 0L;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\uFFFD') {
                replacements++;
                if (replacements > policy.maxReplacements()) {
                    throw new IOException("TXT 无法按 " + encoding.charset.name() + " 解码：损坏字符超过容错上限");
                }
            } else if (c < 0x20 && c != '\n' && c != '\r' && c != '\t' && c != '\f') {
                unexpectedControls++;
            }
        }
        if (replacements > 0L) {
            if (!policy.tolerate(totalChars, replacements, unexpectedControls)) {
                throw new IOException("TXT 无法按 " + encoding.charset.name() + " 解码：损坏字符比例过高");
            }
            System.err.println("OpenLeaf: TXT 解析使用 " + encoding.charset.name() + " 容错解码，替换 " + replacements + " 处损坏字符");
        }
        return text;
    }

    /** Reconstruct the old text partition for migration of pre-1.0 reading positions. */
    public static BookContent parseLegacyText(File file) throws IOException {
        return parseTxt(file, true);
    }

    private static BookContent parseTxt(File file, boolean legacy) throws IOException {
        if (file.length() > MAX_TXT_BYTES) throw new IOException("TXT 文件超过 " + mib(MAX_TXT_BYTES) + " 上限");
        byte[] bytes;
        try (InputStream in = new FileInputStream(file)) {
            bytes = readLimited(in, MAX_TXT_BYTES, "TXT 文件超过 " + mib(MAX_TXT_BYTES) + " 上限", null);
        }
        TextEncoding.Detection encoding = TextEncoding.detect(file, null);
        String text = decodeTextBytes(bytes, encoding, SparseByteTolerance.DEFAULT);
        text = normalizeLines(text);
        String bookTitle = fileTitle(file);
        List<Chapter> chapters = new ArrayList<Chapter>();
        String chapterTitle = bookTitle;
        StringBuilder content = new StringBuilder();
        int position = 0, chapterStart = 0;
        boolean previousBlank = true;
        char fence = 0;
        int fenceWidth = 0;
        while (position < text.length()) {
            int end = text.indexOf('\n', position);
            if (end < 0) end = text.length();
            String line = text.substring(position, end);
            String heading = trimWhitespace(line);
            // Loose headings require visual separation; explicit headings need no blank lines.
            boolean isolated = previousBlank;
            for (int next = end + 1; isolated && next < text.length() && text.charAt(next) != '\n'; next++)
                if (!isWhitespace(text.charAt(next))) isolated = false;
            boolean headingLine;
            if (legacy) {
                headingLine = heading.length() <= 80 && CHINESE_HEADING.matcher(heading).matches();
            } else {
                int markerWidth = 0;
                char marker = heading.isEmpty() ? 0 : heading.charAt(0);
                if (marker == '`' || marker == '~') {
                    while (markerWidth < heading.length() && heading.charAt(markerWidth) == marker) markerWidth++;
                }
                headingLine = fence == 0 && markerWidth < 3 && TextChapterHeadings.isHeading(heading, isolated);
                if (markerWidth >= 3) {
                    if (fence == 0) { fence = marker; fenceWidth = markerWidth; }
                    else if (marker == fence && markerWidth >= fenceWidth && markerWidth == heading.length()) fence = 0;
                }
            }
            if (headingLine) {
                appendTextChapters(chapters, chapterTitle, content.toString(), chapterStart);
                chapterStart = position;
                chapterTitle = heading;
                content.setLength(0);
            }
            previousBlank = heading.isEmpty();
            // Retain headings in chapter text, including otherwise-empty chapter headings.
            content.append(line);
            if (end < text.length()) content.append('\n');
            position = end + 1;
        }
        appendTextChapters(chapters, chapterTitle, content.toString(), chapterStart);
        if (chapters.isEmpty()) throw new IOException("电子书内容为空");
        return new BookContent(bookTitle, chapters);
    }

    private static BookContent parseEpub(File file, Runnable check) throws Exception {
        try (Archive archive = new Archive(file, check)) {
            checkEncryption(archive);
            ContainerHandler container = new ContainerHandler();
            parseXml(archive.read("META-INF/container.xml"), container, "META-INF/container.xml");
            if (container.rootfile == null) throw new IOException("EPUB container.xml 缺少 OPF 路径");
            String opfPath = resolvePath("", container.rootfile);
            PackageHandler opf = new PackageHandler();
            parseXml(archive.read(opfPath), opf, opfPath);
            recoverSpine(archive, opf, opfPath);
            if (opf.spine.isEmpty()) throw new IOException("EPUB 缺少阅读顺序 spine");
            String base = directoryOf(opfPath);
            Map<String, String> labels = tocLabels(archive, opf, base);
            List<Chapter> chapters = new ArrayList<Chapter>();
            int itemNumber = 0;
            for (String id : opf.spine) {
                checkpoint(check);
                Item item = opf.manifest.get(id);
                if (item == null) throw new IOException("EPUB spine 引用了缺失的 manifest 项：" + id);
                if (!isHtmlType(item.mediaType)) {
                    throw new IOException("EPUB spine 含不支持的正文类型：" + item.mediaType);
                }
                String path = resolvePath(base, item.href);
                HtmlHandler html = new HtmlHandler();
                parseContentXml(archive.read(path), html, path);
                itemNumber++;
                String title = chapterTitle(labels, path, html, itemNumber - 1);
                String plain=html.plainText();
                if(plain.isEmpty()&&hasLocalIllustration(archive,directoryOf(path),html.imageReferences,base,opf.manifest))
                    plain="[图文章节：请使用图文模式查看插图]";
                appendChapters(chapters, title, plain, itemNumber - 1);
            }
            if (chapters.isEmpty()) throw new IOException("电子书内容为空");
            String title = trimWhitespace(opf.title.toString());
            return new BookContent(title.isEmpty() ? fileTitle(file) : boundedTitle(title), chapters);
        }
    }

    /**
     * 与 {@link #parseEpub(File, Runnable)} 同源的 EPUB 流式入口：DRM 检查、Archive 安全校验、
     * container/OPF 解析、tocLabels、标题决策、图文章节占位与 appendChapters 切分全部复用既有设施，
     * 唯一差异是把每个分片交给 {@link ChapterSink}，不构建 BookContent、不积累全书章节列表。
     *
     * @return 书名，与 parseEpub 的 BookContent.title 完全同源
     */
    public static String indexEpub(File file, ChapterSink sink) throws Exception {
        if (file == null || !file.isFile() || !file.canRead()) throw new IOException("电子书文件不存在或不可读取");
        if (file.length() > MAX_IMPORT_BYTES) throw new IOException("导入文件超过 " + mib(MAX_IMPORT_BYTES) + " 上限");
        if (sink == null) throw new NullPointerException("sink");
        try (Archive archive = new Archive(file)) {
            checkEncryption(archive);
            ContainerHandler container = new ContainerHandler();
            parseXml(archive.read("META-INF/container.xml"), container, "META-INF/container.xml");
            if (container.rootfile == null) throw new IOException("EPUB container.xml 缺少 OPF 路径");
            String opfPath = resolvePath("", container.rootfile);
            PackageHandler opf = new PackageHandler();
            parseXml(archive.read(opfPath), opf, opfPath);
            recoverSpine(archive, opf, opfPath);
            if (opf.spine.isEmpty()) throw new IOException("EPUB 缺少阅读顺序 spine");
            String base = directoryOf(opfPath);
            Map<String, String> labels = tocLabels(archive, opf, base);
            List<Chapter> parts = new ArrayList<Chapter>();
            int itemNumber = 0;
            int produced = 0;
            for (String id : opf.spine) {
                Item item = opf.manifest.get(id);
                if (item == null) throw new IOException("EPUB spine 引用了缺失的 manifest 项：" + id);
                if (!isHtmlType(item.mediaType)) {
                    throw new IOException("EPUB spine 含不支持的正文类型：" + item.mediaType);
                }
                String path = resolvePath(base, item.href);
                HtmlHandler html = new HtmlHandler();
                parseContentXml(archive.read(path), html, path);
                itemNumber++;
                String title = chapterTitle(labels, path, html, itemNumber - 1);
                String plain = html.plainText();
                if (plain.isEmpty() && hasLocalIllustration(archive, directoryOf(path), html.imageReferences, base, opf.manifest))
                    plain = "[图文章节：请使用图文模式查看插图]";
                // 复用既有切分语义；parts 仅是当前 spine 的临时分片，逐章清空，不随全书累积。
                parts.clear();
                appendChaptersPublic(parts, title, plain, itemNumber - 1,
                        MAX_EPUB_CHAPTERS - produced);
                for (Chapter part : parts) {
                    sink.accept(part.title, part.text, part.spineIndex);
                    produced++;
                }
            }
            if (produced == 0) throw new IOException("电子书内容为空");
            String title = trimWhitespace(opf.title.toString());
            return title.isEmpty() ? fileTitle(file) : boundedTitle(title);
        }
    }

    /**
     * 与 {@link #indexEpub(File, ChapterSink)} 同构的 MOBI 流式入口：纯 JVM，不引用任何 Android/JNI 类型。
     * 书名走既有 validate 路径（与 parse(mobi) 的 BookContent.title 同源），正文由注入的 decoder
     * 逐段切章后交给 sink，不构建 BookContent、不积累全书章节列表。
     * DRM 拒绝与无 so 降级文案仍由 requireMobiDecoder / decoder 原样透出。
     *
     * @return 书名
     */
    public static String indexMobi(File file, ChapterSink sink) throws Exception {
        return indexMobi(file, sink, null);
    }

    public static String indexMobi(File file, ChapterSink sink, List<MobiChapters.TocEntry> tocOut) throws Exception {
        if (file == null || !file.isFile() || !file.canRead()) throw new IOException("电子书文件不存在或不可读取");
        if (file.length() > MAX_IMPORT_BYTES) throw new IOException("导入文件超过 " + mib(MAX_IMPORT_BYTES) + " 上限");
        if (sink == null) throw new NullPointerException("sink");
        String title = validateForImport(file, "mobi", null);
        requireMobiDecoder().stream(file, sink, tocOut);
        return title;
    }

    /** 供 ChapterSink 实现方复用既有切分语义（20000 边界、回退与代理对裁剪）的公开胶囊。 */
    public static void appendChaptersPublic(List<Chapter> out, String title, String content, int spineIndex)
            throws IOException {
        appendChapters(out, title, content, spineIndex, MAX_EPUB_CHAPTERS, MAX_EPUB_CHAPTERS);
    }

    /** EPUB stream variant that enforces the remaining book-wide chapter budget for the current spine. */
    public static void appendChaptersPublic(List<Chapter> out, String title, String content, int spineIndex,
                                            int chapterBudget) throws IOException {
        appendChapters(out, title, content, spineIndex, chapterBudget, MAX_EPUB_CHAPTERS);
    }

    private static String chapterTitle(Map<String, String> labels, String path, HtmlHandler html, int spineIndex) {
        String title = labels.get(path);
        if (title == null || title.isEmpty()) title = trimWhitespace(html.heading.toString());
        if (title.isEmpty()) title = trimWhitespace(html.title.toString());
        return title.isEmpty() ? "第" + (spineIndex + 1) + "章" : boundedTitle(title);
    }

    /** TOCs supply labels, never a replacement reading order. A file with multiple anchor links
     * keeps the first such label; the existing reader navigates by spine file, not by anchor. */
    static Map<String, String> tocLabels(Archive archive, PackageHandler opf, String base) {
        Map<String, String> labels = new HashMap<String, String>();
        Set<String> spinePaths = new HashSet<String>();
        for (String id : opf.spine) {
            Item item = opf.manifest.get(id);
            if (item != null) try { spinePaths.add(resolvePath(base, item.href)); }
            catch (IOException ignored) { /* The main spine pass reports invalid content. */ }
        }
        for (Item item : opf.manifest.values()) {
            if (hasToken(item.properties, "nav") && isHtmlType(item.mediaType)) {
                readToc(archive, item, base, spinePaths, labels, false, opf.comicBase != null);
                break;
            }
        }
        if (labels.size() < spinePaths.size()) {
            Item ncx = opf.manifest.get(opf.ncxId);
            if (ncx == null || !"application/x-dtbncx+xml".equals(ncx.mediaType)) {
                ncx = null;
                for (Item item : opf.manifest.values()) if ("application/x-dtbncx+xml".equals(item.mediaType)) {
                    ncx = item;
                    break;
                }
            }
            if (ncx != null) readToc(archive, ncx, base, spinePaths, labels, true, false);
        }
        return labels;
    }

    static boolean hasToken(String tokens, String token) {
        if (tokens != null) for (String value : tokens.split("\\s+")) if (token.equals(value)) return true;
        return false;
    }

    private static void readToc(Archive archive, Item item, String base, Set<String> spinePaths,
            Map<String, String> labels, boolean ncx, boolean allowPlainNav) {
        try {
            String path = resolvePath(base, item.href);
            Long size = archive.sizes.get(path);
            if (size == null || size > 2L * 1024 * 1024) return;
            TocHandler handler = new TocHandler(ncx, allowPlainNav);
            parseXml(archive.readDisplay(path), handler, path);
            for (TocLink link : handler.links) {
                if (link.href == null || link.href.length() > 8192) continue;
                String title = boundedTitle(link.label.toString());
                if (title.isEmpty()) continue;
                try {
                    String target = resolvePath(directoryOf(path), link.href.trim());
                    if (spinePaths.contains(target)) labels.putIfAbsent(target, title);
                } catch (IOException ignored) { /* TOC metadata cannot access anything outside the archive. */ }
            }
        } catch (IOException ignored) { /* Missing/broken optional TOC must not hide readable content. */ }
    }

    private static final class TocLink {
        String href;
        final int depth;
        final StringBuilder label = new StringBuilder();
        TocLink(int depth) { this.depth = depth; }
    }

    /** Streaming metadata reader for EPUB 3 nav and EPUB 2 NCX. */
    private static final class TocHandler extends DefaultHandler {
        final boolean ncx, allowPlainNav;
        final List<TocLink> links = new ArrayList<TocLink>();
        final ArrayDeque<TocLink> points = new ArrayDeque<TocLink>();
        int depth, section = -1, labelDepth = -1, textDepth = -1, ignoredDepth = -1;
        TocLink anchor;
        TocHandler(boolean ncx, boolean allowPlainNav) {
            this.ncx = ncx;
            this.allowPlainNav = allowPlainNav;
        }

        @Override public void startElement(String uri, String local, String q, Attributes a) {
            depth++;
            String name = element(local, q);
            if (ignoredDepth > 0) return;
            if ("script".equals(name) || "style".equals(name)) { ignoredDepth = depth; return; }
            if (section < 0) {
                if (ncx ? "navmap".equals(name) : "nav".equals(name) &&
                        (hasToken(a.getValue("http://www.idpf.org/2007/ops", "type"), "toc") ||
                         hasToken(a.getValue("role"), "doc-toc") ||
                         // Next 也接受只在 OPF 中标为 nav 的无类型目录，不采集页码、地标等专用导航。
                         allowPlainNav && a.getValue("http://www.idpf.org/2007/ops", "type") == null
                                 && a.getValue("role") == null)) section = depth;
                return;
            }
            if (ncx) {
                if ("navpoint".equals(name)) {
                    if (links.size() >= MAX_ZIP_ENTRIES) { ignoredDepth = depth; return; }
                    TocLink link = new TocLink(depth);
                    points.addLast(link);
                    links.add(link); // Preorder, so a parent is recorded before a nested point.
                } else if (!points.isEmpty()) {
                    TocLink link = points.peekLast();
                    if (depth == link.depth + 1 && "content".equals(name) && link.href == null) link.href = a.getValue("src");
                    if (depth == link.depth + 1 && "navlabel".equals(name)) labelDepth = depth;
                    if (labelDepth > 0 && depth == labelDepth + 1 && "text".equals(name)) textDepth = depth;
                }
            } else if ("a".equals(name) && anchor == null && links.size() < MAX_ZIP_ENTRIES) {
                anchor = new TocLink(depth);
                anchor.href = a.getValue("href");
                links.add(anchor);
            }
        }

        @Override public void characters(char[] chars, int start, int length) {
            if (ignoredDepth > 0) return;
            TocLink link = ncx ? (textDepth > 0 ? points.peekLast() : null) : anchor;
            if (link != null) link.label.append(chars, start, Math.min(length, 4096 - link.label.length()));
        }

        @Override public void endElement(String uri, String local, String q) {
            if (ignoredDepth > 0) {
                if (depth == ignoredDepth) ignoredDepth = -1;
                depth--;
                return;
            }
            if (depth == section) section = -1;
            if (depth == labelDepth) labelDepth = -1;
            if (depth == textDepth) textDepth = -1;
            if (anchor != null && depth == anchor.depth) anchor = null;
            if (!points.isEmpty() && depth == points.peekLast().depth) points.removeLast();
            depth--;
        }
    }

    private static boolean hasLocalIllustration(Archive archive,String chapterBase,List<String> references,
            String packageBase,Map<String,Item> manifest){
        Set<String> allowed=new HashSet<String>();
        for(Item item:manifest.values())if(rasterMime(item.mediaType)!=null || rasterMime(inferMediaType(item.href))!=null){
            try{allowed.add(resolvePath(packageBase,item.href));}catch(IOException unsafe){/* Optional external images are unavailable offline. */}
        }
        for(String reference:references)try{
            String path=resolvePath(chapterBase,reference);
            if(allowed.contains(path)&&archive.entries.containsKey(path))return true;
        }catch(IOException unsafe){/* Never treat unsafe resources as image-only content. */}
        return false;
    }

    /** Offline illustrated EPUB. HTML is a sanitized body fragment; image keys are opaque tokens. */
    public static IllustratedBook openIllustrated(File file) throws Exception {
        return new IllustratedBook(file, false);
    }

    /** Reading entry: validates the archive/package eagerly, sanitizes chapter XML on demand.
     * Uncatalogued titles are placeholders until that chapter or the contents list is requested. */
    public static IllustratedBook openIllustratedForReading(File file) throws Exception {
        return openIllustratedForReading(file, null);
    }

    public static IllustratedBook openIllustratedForReading(File file, java.util.function.Consumer<String> trace) throws Exception {
        return new IllustratedBook(file, true, trace);
    }

    public static final class EpubImage {
        public final String mime;
        public final byte[] bytes;
        EpubImage(String mime, byte[] bytes) { this.mime = mime; this.bytes = bytes; }
    }

    public static final class EpubFont {
        public final String mime;
        public final byte[] bytes;
        EpubFont(String mime, byte[] bytes) { this.mime = mime; this.bytes = bytes; }
    }

    /** Embedded media track extracted from an EPUB ZIP; bytes are caller-owned and bounded. */
    public static final class EpubVideo {
        public final String mime;
        public final byte[] bytes;
        EpubVideo(String mime, byte[] bytes) { this.mime = mime; this.bytes = bytes; }
    }

    public static final class IllustratedBook implements AutoCloseable {
        private final Archive archive;
        private final List<String> paths = new ArrayList<String>();
        private final List<String> titles = new ArrayList<String>();
        private final Set<Integer> unresolvedTitles = new HashSet<Integer>();
        private final Map<String, String> imagePaths = new LinkedHashMap<String, String>();
        private final Map<String, String> pathTokens = new HashMap<String, String>();
        private final Map<String, String> imageTypes = new HashMap<String, String>();
        private final Set<String> stylesheetPaths = new HashSet<String>();
        private final Set<String> fontResources = new HashSet<String>();
        private final Map<String, String> fontPaths = new LinkedHashMap<String, String>();
        private final Map<String, String> fontTokens = new HashMap<String, String>();
        private final Map<String, String> videoPaths = new LinkedHashMap<String, String>();
        private final Map<String, String> videoTypes = new HashMap<String, String>();
        private final Map<String, String> videoTokens = new HashMap<String, String>();
        // Shared image/font payload budget per open book; synchronized public methods own access.
        private static final int RESOURCE_CACHE_BYTES = 4 * 1024 * 1024;
        private static final int RESOURCE_CACHE_ENTRY_BYTES = 1024 * 1024;
        private final LinkedHashMap<String, byte[]> resourceCache = new LinkedHashMap<String, byte[]>(16, 0.75f, true);
        private int resourceCacheBytes;
        private boolean closed;
        public final String bookTitle;

        private IllustratedBook(File file, boolean lazyChapters) throws Exception {
            this(file, lazyChapters, null);
        }

        private IllustratedBook(File file, boolean lazyChapters, java.util.function.Consumer<String> trace) throws Exception {
            if (file == null || !file.isFile() || file.length() > MAX_IMPORT_BYTES)
                throw new IOException("EPUB 文件不可读取或超过 " + mib(MAX_IMPORT_BYTES));
            archive = new Archive(file);
            boolean success = false;
            try {
                if (trace != null) trace.accept("zip-validated");
                checkEncryption(archive);
                ContainerHandler container = new ContainerHandler();
                parseXml(archive.read("META-INF/container.xml"), container, "META-INF/container.xml");
                if (container.rootfile == null) throw new IOException("EPUB 缺少OPF文件");
                String opfPath = resolvePath("", container.rootfile);
                PackageHandler opf = new PackageHandler();
                parseXml(archive.read(opfPath), opf, opfPath);
                recoverSpine(archive, opf, opfPath);
                if (trace != null) trace.accept("opf-ready");
                if (opf.spine.isEmpty()) throw new IOException("EPUB 缺少阅读顺序");
                bookTitle = trimWhitespace(opf.title.toString()).isEmpty() ? fileTitle(file) : boundedTitle(opf.title.toString());
                String base = directoryOf(opfPath);
                for (Item item : opf.manifest.values()) {
                    String type = rasterMime(item.mediaType);
                    if (type == null) type = rasterMime(inferMediaType(item.href));
                    if (type != null) {
                        try { String path = resolvePath(base, item.href); imageTypes.put(path, type); }
                        catch (IOException unavailable) { /* Optional external images remain unavailable offline. */ }
                    } else if ("text/css".equals(item.mediaType) || isFontType(item.mediaType)) {
                        try {
                            String path = resolvePath(base, item.href);
                            if ("text/css".equals(item.mediaType)) stylesheetPaths.add(path);
                            else fontResources.add(path);
                        } catch (IOException unavailable) { /* Remote optional resources remain unavailable offline. */ }
                    } else if (isVideoType(item.mediaType)) {
                        try { videoTypes.put(resolvePath(base, item.href), item.mediaType); }
                        catch (IOException unavailable) { /* Remote video remains unavailable offline. */ }
                    }
                }
                Map<String, String> labels = tocLabels(archive, opf, base);
                if (trace != null) trace.accept("toc-ready");
                for (String id : opf.spine) {
                    Item item = opf.manifest.get(id);
                    if (item == null || !isHtmlType(item.mediaType))
                        throw new IOException("EPUB 含不支持的正文类型");
                    String path = resolvePath(base, item.href);
                    paths.add(path);
                    int index = paths.size() - 1;
                    String label = labels.get(path);
                    if (lazyChapters) {
                        titles.add(label == null || label.isEmpty() ? "第" + (index + 1) + "章" : boundedTitle(label));
                        if (label == null || label.isEmpty()) unresolvedTitles.add(index);
                    } else {
                        HtmlHandler text = new HtmlHandler();
                        parseContentXml(archive.readDisplay(path), text, path);
                        titles.add(chapterTitle(labels, path, text, index));
                    }
                }
                success = true;
            } finally {
                if (!success) archive.close();
            }
        }

        public synchronized int size() { return paths.size(); }
        public synchronized String title(int index) { return titles.get(index); }
        /** Constant-time title, which may be a placeholder in the reading entry. */
        public synchronized String titleHint(int index) { return titles.get(index); }
        public synchronized String resolveTitle(int index) throws IOException {
            requireOpen();
            if (unresolvedTitles.contains(index)) {
                String path = paths.get(index);
                HtmlHandler metadata = new HtmlHandler(false);
                parseContentXml(archive.readDisplay(path), metadata, path);
                rememberTitle(index, metadata);
            }
            return titles.get(index);
        }
        private void rememberTitle(int index, HtmlHandler metadata) {
            if (!unresolvedTitles.remove(index)) return;
            titles.set(index, chapterTitle(Collections.<String, String>emptyMap(), paths.get(index), metadata, index));
        }
        /** 默认：套用原书 CSS（安全白名单内联），并输出 data-cfi 结构锚点。 */
        public synchronized String html(int index) throws IOException {
            return html(index, true);
        }

        /**
         * 渲染章节 HTML 片段。
         * @param applyBookCss true=套用清洗后的原书样式；false=由应用统一样式接管。
         * 两种情况都会输出 data-cfi 结构锚点（基于渲染后 DOM 路径，稳定不依赖原书 id/class）。
         */
        public synchronized String html(int index, boolean applyBookCss) throws IOException {
            return html(index, applyBookCss, Collections.<String, String>emptyMap());
        }

        /**
         * 渲染章节 HTML 片段，并叠加调用方提供的外部 CSS 规则（设计 §1.2）。
         *
         * @param extraRules 已经过 parseCss() 白名单清洗的 selector → 声明串；可为 null。
         *                   合并时排在书内规则之后，同一 selector 的声明追加在末尾 → 同名属性用户优先。
         *                   传入空 map 时与 html(index, applyBookCss) 逐字节等价。
         */
        public synchronized String html(int index, boolean applyBookCss, Map<String, String> extraRules) throws IOException {
            return html(index, applyBookCss, extraRules, false);
        }
        /** Font fallback is immutable per render; different books never share a mode flag. */
        public synchronized String html(int index, boolean applyBookCss, Map<String, String> extraRules,
                boolean cjkSerifFallback) throws IOException {
            requireOpen();
            String path = paths.get(index);
            Map<String, String> rules = new LinkedHashMap<String, String>();
            if (extraRules != null) for (Map.Entry<String, String> entry : extraRules.entrySet()) {
                String selector = entry.getKey();
                String addition = entry.getValue();
                if (selector == null || addition == null || addition.isEmpty()) continue;
                String previous = rules.get(selector);
                String combined = (previous == null ? "" : previous) + addition;
                if (combined.length() <= 4096) rules.put(selector, combined);
            }
            byte[] chapterBytes = archive.readDisplay(path);
            RichHandler handler = new RichHandler(this, directoryOf(path), rules, applyBookCss, cjkSerifFallback,
                    unresolvedTitles.contains(index), preScanVideoSources(chapterBytes));
            parseContentXml(chapterBytes, handler, path);
            String style = handler.stylesheet.length() == 0 ? "" : "<style>" + handler.stylesheet + "</style>";
            if (style.length() + handler.result.length() > 4 * 1024 * 1024)
                throw new IOException("EPUB 图文章节过大，请改用纯文字模式：" + path);
            if (handler.metadata != null) rememberTitle(index, handler.metadata);
            return style + handler.result;
        }
        public synchronized EpubImage image(String token) throws IOException {
            requireOpen();
            String path = imagePaths.get(token);
            if (path == null) return null;
            byte[] bytes = resourceCache.get(path);
            if (bytes == null) bytes = archive.readDisplay(path);
            else bytes = bytes.clone();
            String declared = imageTypes.get(path);
            String actual = imageSignature(bytes);
            if (actual == null || !actual.equals(declared)) return null;
            cacheResource(path, bytes);
            return new EpubImage(actual, bytes);
        }
        private String imageToken(String base, String reference) {
            try {
                String path = resolvePath(base, reference);
                if (!imageTypes.containsKey(path) || !archive.entries.containsKey(path)) return null;
                String token = pathTokens.get(path);
                if (token == null) {
                    token = Integer.toString(imagePaths.size());
                    pathTokens.put(path, token); imagePaths.put(token, path);
                }
                return token;
            } catch (IOException unsafe) { return null; }
        }
        public synchronized String videoPath(String token) {
            if (closed) return null;
            return videoPaths.get(token);
        }
        public synchronized EpubVideo video(String token) throws IOException {
            requireOpen();
            String path = videoPaths.get(token);
            if (path == null) return null;
            String declared = videoTypes.get(path);
            byte[] bytes = archive.readDisplay(path);
            String mime = videoMime(bytes, declared);
            if (!isVideoType(mime)) return null;
            return new EpubVideo(mime, bytes);
        }
        private String videoToken(String base, String reference) {
            try {
                String path = resolvePath(base, reference);
                if (!videoTypes.containsKey(path) || !archive.entries.containsKey(path)) return null;
                String token = videoTokens.get(path);
                if (token == null) {
                    token = "v" + videoTokens.size();
                    videoTokens.put(path, token); videoPaths.put(token, path);
                }
                return token;
            } catch (IOException unsafe) { return null; }
        }
        private static String videoMime(byte[] bytes, String declared) {
            if (bytes.length >= 12 && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p')
                return "video/mp4";
            if (bytes.length >= 4 && bytes[0] == 0x1A && bytes[1] == 0x45 && bytes[2] == (byte) 0xDF && bytes[3] == (byte) 0xA3)
                return "video/webm";
            if (bytes.length >= 4 && "RIFF".equals(new String(bytes, 0, 4, StandardCharsets.US_ASCII))
                    && bytes.length >= 12 && "WEBP".equals(new String(bytes, 8, 4, StandardCharsets.US_ASCII)))
                return null; // Guard against images mislabeled as video in OPF.
            return declared;
        }
        public synchronized EpubFont font(String token) throws IOException {
            requireOpen();
            String path = fontPaths.get(token);
            if (path == null) return null;
            Long size = archive.sizes.get(path);
            if (size == null || size > 8L * 1024 * 1024) return null;
            byte[] bytes = resourceCache.get(path);
            if (bytes == null) bytes = archive.readDisplay(path);
            else bytes = bytes.clone();
            String mime = fontSignature(bytes);
            if (mime == null) return null;
            cacheResource(path, bytes);
            return new EpubFont(mime, bytes);
        }
        private void cacheResource(String path, byte[] bytes) {
            if (bytes.length > RESOURCE_CACHE_ENTRY_BYTES || resourceCache.containsKey(path)) return;
            while (resourceCacheBytes + bytes.length > RESOURCE_CACHE_BYTES) {
                String oldest = resourceCache.keySet().iterator().next();
                resourceCacheBytes -= resourceCache.remove(oldest).length;
            }
            // Public resource arrays remain caller-owned, including the first (cold) result.
            resourceCache.put(path, bytes.clone());
            resourceCacheBytes += bytes.length;
        }
        private EpubStyles.Resources resources(final String base) {
            return new EpubStyles.Resources() {
                @Override public String resolve(String reference, boolean font) {
                    String token = font ? fontToken(base, reference) : imageToken(base, reference);
                    return token == null ? null : (font ? "font/" : "image/") + token;
                }
            };
        }
        private String fontToken(String base, String reference) {
            try {
                String path = resolvePath(base, reference);
                ZipEntry entry = archive.entries.get(path);
                Long size = archive.sizes.get(path);
                if (!fontResources.contains(path) || entry == null || entry.isDirectory()
                        || size == null || size > 8L * 1024 * 1024) return null;
                String token = fontTokens.get(path);
                if (token == null) {
                    token = Integer.toString(fontPaths.size());
                    fontTokens.put(path, token); fontPaths.put(token, path);
                }
                return token;
            } catch (IOException unsafe) { return null; }
        }
        private String stylesheetPath(String base, String reference) {
            try {
                String path = resolvePath(base, reference);
                ZipEntry entry = archive.entries.get(path);
                Long size = archive.sizes.get(path);
                return stylesheetPaths.contains(path) && entry != null && !entry.isDirectory()
                        && size != null && size <= 512 * 1024 ? path : null;
            } catch (IOException unsafe) { return null; }
        }
        private void requireOpen() throws IOException { if (closed) throw new IOException("EPUB 已关闭"); }
        @Override public synchronized void close() throws IOException {
            if (!closed) {
                closed = true;
                resourceCache.clear();
                resourceCacheBytes = 0;
                archive.close();
            }
        }
    }

    private static void checkEncryption(Archive archive) throws IOException {
        if (archive.encryptionChecked) return;
        archive.encryptionChecked = true;
        for (String path : archive.entries.keySet()) {
            String lower = path.toLowerCase(Locale.ROOT);
            if (lower.equals("meta-inf/rights.xml") || lower.equals("meta-inf/license.lcpl"))
                throw new IOException("此EPUB包含DRM版权保护，暂不支持解密");
        }
        for (String path : archive.entries.keySet()) {
            if (!path.equalsIgnoreCase("META-INF/encryption.xml")) continue;
            EncryptionHandler encryption = new EncryptionHandler();
            parseXml(archive.read(path), encryption, path);
            if (encryption.records == 0 || encryption.invalid)
                throw new IOException("此EPUB包含DRM或不完整的加密声明");
            archive.orphanTargets.addAll(encryption.unsupportedTargets);
        }
        if (!archive.orphanTargets.isEmpty()) archive.requireUnencryptedHeaders();
    }

    /** An unsupported declaration may be stale only when no plausible local target exists. */
    private static void checkOrphanTargets(Archive archive, String opfPath) throws IOException {
        for (String target : archive.orphanTargets) {
            checkpoint(archive.check);
            String path;
            try {
                URI uri = new URI(target.replace(" ", "%20"));
                if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawQuery() != null
                        || uri.getRawFragment() != null) throw new IOException("非本地目标");
                path = uri.getPath();
                if (path == null || path.isEmpty() || path.startsWith("/") || path.endsWith("/")
                        || path.indexOf('\\') >= 0 || hasUnsafeCharacters(path)) throw new IOException("无效目标");
                for (String part : path.split("/", -1))
                    if (part.isEmpty() || part.equals(".") || part.equals("..")) throw new IOException("不安全目标");
            } catch (Exception unsafe) {
                throw new IOException("此EPUB包含DRM或不安全的加密目标", unsafe);
            }
            String leaf = path.substring(path.lastIndexOf('/') + 1);
            String opfRelative = directoryOf(opfPath) + path;
            String metadataRelative = "META-INF/" + path;
            for (String entry : archive.entries.keySet()) {
                checkpoint(archive.check);
                String alias = entry;
                // ZIP names may contain URI escapes literally; uncertainty must fail closed.
                try { alias = new URI(entry.replace(" ", "%20")).getPath(); }
                catch (Exception malformedAlias) { /* Compare the literal name below as well. */ }
                if (encryptionAlias(entry, path, opfRelative, metadataRelative, leaf)
                        || (alias != null && encryptionAlias(alias, path, opfRelative, metadataRelative, leaf)))
                    throw new IOException("此EPUB包含DRM或实际存在的加密资源");
            }
        }
    }

    private static boolean encryptionAlias(String entry, String root, String opf, String metadata, String leaf) {
        String withoutSlash = entry.endsWith("/") ? entry.substring(0, entry.length() - 1) : entry;
        return withoutSlash.equalsIgnoreCase(root) || withoutSlash.equalsIgnoreCase(opf)
                || withoutSlash.equalsIgnoreCase(metadata)
                || withoutSlash.substring(withoutSlash.lastIndexOf('/') + 1).equalsIgnoreCase(leaf);
    }

    /** Only the exceptional orphan path pays for a complete, non-accumulating content preflight. */
    private static void preflightOrphanSpine(Archive archive, PackageHandler opf, String opfPath) throws IOException {
        if (archive.orphanTargets.isEmpty()) return;
        checkOrphanTargets(archive, opfPath);
        long bytes = 0;
        if (opf.spine.isEmpty()) throw new IOException("EPUB 缺少阅读顺序 spine");
        for (String id : opf.spine) {
            checkpoint(archive.check);
            String path = resolvePath(directoryOf(opfPath), opf.manifest.get(id).href);
            bytes += archive.sizes.get(path).longValue();
            if (bytes > MAX_EPUB_REFERENCED_BYTES) throw new IOException("EPUB 正文预检读取超过上限");
            BodyEnvelope envelope = new BodyEnvelope();
            // readDisplay keeps this independent preflight budget separate from the normal read budget.
            // decodeXml is strict; parseContentXml applies only the existing bounded HTML recovery.
            parseContentXml(archive.readDisplay(path), envelope, path);
            if (!envelope.html || !envelope.body || envelope.depth != 0)
                throw new IOException("EPUB 孤立加密声明的正文缺少 HTML/body：" + path);
        }
    }

    private static final class BodyEnvelope extends DefaultHandler {
        int depth;
        int htmlDepth;
        boolean html, body;
        @Override public void startElement(String uri, String local, String q, Attributes a) throws SAXException {
            depth++;
            String name = element(local, q);
            if (depth == 1 && name.equals("html")) { html = true; htmlDepth = depth; }
            if (name.equals("body") && htmlDepth > 0 && depth == htmlDepth + 1) body = true;
        }
        @Override public void endElement(String uri, String local, String q) { depth--; }
    }

    private static String rasterMime(String mime) {
        mime = baseMediaType(mime);
        if ("image/png".equals(mime) || "image/jpeg".equals(mime) || "image/gif".equals(mime) || "image/webp".equals(mime)) return mime;
        if ("image/jpg".equals(mime)) return "image/jpeg";
        return null;
    }
    private static String baseMediaType(String mime) {
        if (mime == null) return "";
        String value = mime.trim().toLowerCase(Locale.ROOT);
        int parameter = value.indexOf(';');
        return parameter < 0 ? value : value.substring(0, parameter).trim();
    }
    private static boolean isHtmlType(String mime) {
        String base = baseMediaType(mime);
        return "application/xhtml+xml".equals(base) || "text/html".equals(base);
    }
    /** Infer optional EPUB manifest media types from a known local filename suffix only. */
    private static String inferMediaType(String href) {
        if (href == null) return null;
        String path = href;
        int fragment = path.indexOf('#');
        if (fragment >= 0) path = path.substring(0, fragment);
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".xhtml") || lower.endsWith(".xhtm")) return "application/xhtml+xml";
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
        if (lower.endsWith(".css")) return "text/css";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".woff2")) return "font/woff2";
        if (lower.endsWith(".woff")) return "font/woff";
        if (lower.endsWith(".ttf")) return "font/ttf";
        if (lower.endsWith(".otf")) return "font/otf";
        if (lower.endsWith(".ncx")) return "application/x-dtbncx+xml";
        return null;
    }
    private static String imageSignature(byte[] bytes) {
        if (bytes.length >= 8 && hasPrefix(bytes, 137, 80, 78, 71, 13, 10, 26, 10)) return "image/png";
        if (bytes.length >= 3 && hasPrefix(bytes, 255, 216, 255)) return "image/jpeg";
        if (bytes.length >= 6 && new String(bytes, 0, 6, StandardCharsets.US_ASCII).matches("GIF8[79]a")) return "image/gif";
        if (bytes.length >= 12 && new String(bytes, 0, 4, StandardCharsets.US_ASCII).equals("RIFF")
                && new String(bytes, 8, 4, StandardCharsets.US_ASCII).equals("WEBP")) return "image/webp";
        return null;
    }

    private static boolean isVideoType(String type) {
        String mime = baseMediaType(type);
        return mime.startsWith("video/") || "application/ogg".equals(mime);
    }
    private static boolean isFontType(String type) {
        type = baseMediaType(type);
        return "font/ttf".equals(type) || "font/otf".equals(type) || "font/woff".equals(type)
                || "font/woff2".equals(type) || "application/font-sfnt".equals(type)
                || "application/vnd.ms-opentype".equals(type) || "application/x-font-opentype".equals(type)
                || "application/x-font-ttf".equals(type) || "application/x-font-truetype".equals(type)
                || "application/font-woff".equals(type) || "application/x-font-woff".equals(type);
    }
    private static String fontSignature(byte[] bytes) {
        if (bytes.length < 14) return null;
        if (hasPrefix(bytes, 0, 1, 0, 0) || hasPrefix(bytes, 79, 84, 84, 79)) {
            int tables = ((bytes[4] & 255) << 8) | (bytes[5] & 255);
            if (tables == 0 || tables > 4096 || 12L + 16L * tables > bytes.length) return null;
            for (int i = 0; i < tables; i++) {
                int p = 12 + i * 16;
                long offset = bigEndian32(bytes, p + 8), length = bigEndian32(bytes, p + 12);
                if (offset > bytes.length || length > bytes.length - offset) return null;
            }
            return bytes[0] == 0 ? "font/ttf" : "font/otf";
        }
        if (hasPrefix(bytes, 119, 79, 70, 70) || hasPrefix(bytes, 119, 79, 70, 50)) {
            boolean second = bytes[3] == 50;
            int tables = ((bytes[12] & 255) << 8) | (bytes[13] & 255);
            if (bytes.length < (second ? 48 : 44) || tables == 0 || tables > 4096
                    || bigEndian32(bytes, 8) != bytes.length || (!second && 44L + 20L * tables > bytes.length)) return null;
            return second ? "font/woff2" : "font/woff";
        }
        return null;
    }
    private static long bigEndian32(byte[] bytes, int offset) {
        return ((long) (bytes[offset] & 255) << 24) | ((long) (bytes[offset + 1] & 255) << 16)
                | ((long) (bytes[offset + 2] & 255) << 8) | (bytes[offset + 3] & 255);
    }

    public static final class CoverData {
        public final String mime;
        public final byte[] bytes;
        CoverData(String mime, byte[] bytes) { this.mime = mime; this.bytes = bytes; }
    }

    /** The Android thumbnail encoder accepts at most 12 MiB per image. */
    public static final int MAX_COVER_BYTES = 12 * 1024 * 1024;

    /** Explicit package declarations take priority over file-name guesses and the first image. */
    public static CoverData discoverCover(File file) throws Exception {
        return discoverCover(file, bytes -> true);
    }

    /** Android can reject truncated rasters that pass a magic-number check and try the next candidate. */
    public static CoverData discoverCover(File file, java.util.function.Predicate<byte[]> decodable) throws Exception {
        if (file == null || !file.isFile() || !file.canRead()) return null;
        try (Archive archive = new Archive(file, null)) {
            checkEncryption(archive);
            ContainerHandler container = new ContainerHandler();
            parseXml(archive.read("META-INF/container.xml"), container, "META-INF/container.xml");
            if (container.rootfile == null) return null;
            String opfPath = resolvePath("", container.rootfile);
            PackageHandler opf = new PackageHandler();
            parseXml(archive.read(opfPath), opf, opfPath);
            recoverSpine(archive, opf, opfPath);
            String base = directoryOf(opfPath);
            return new CoverSearch(archive, opf, base, decodable).find();
        }
    }

    private static final class CoverSearch {
        final Archive archive;
        final PackageHandler opf;
        final String base;
        final java.util.function.Predicate<byte[]> decodable;
        final Set<String> pictures = new java.util.LinkedHashSet<>();
        final Set<String> pages = new HashSet<>();
        final Set<String> tried = new HashSet<>();
        int pageAttempts, pictureAttempts;
        long remaining = 32L * 1024 * 1024;

        CoverSearch(Archive archive, PackageHandler opf, String base, java.util.function.Predicate<byte[]> decodable) {
            this.archive = archive;
            this.opf = opf;
            this.base = base;
            this.decodable = decodable;
            for (Item item : opf.manifest.values()) {
                String path = local(base, item.href);
                if (path == null || !archive.entries.containsKey(path)) continue;
                if (rasterMime(item.mediaType) != null || rasterMime(inferMediaType(item.href)) != null) pictures.add(path);
                else if (isHtmlType(item.mediaType) || isHtmlType(inferMediaType(item.href))) pages.add(path);
            }
        }

        private String local(String directory, String href) {
            if (href == null) return null;
            try { return resolvePath(directory, href); }
            catch (IOException unavailable) { return null; }
        }

        CoverData find() throws IOException {
            CoverData found;
            for (Item item : opf.manifest.values()) {
                if (hasToken(item.properties, "cover-image") && (found = candidate(item.href)) != null) return found;
            }
            if (opf.coverMetaId != null) {
                Item item = opf.manifest.get(opf.coverMetaId);
                if ((found = candidate(item == null ? opf.coverMetaId : item.href)) != null) return found;
            }
            if ((found = candidate(opf.guideCoverHref)) != null) return found;
            for (Map.Entry<String, Item> entry : opf.manifest.entrySet()) {
                Item item = entry.getValue();
                if ((hasToken(item.properties, "cover") || "cover".equalsIgnoreCase(entry.getKey())
                        || safeLower(item.href).contains("cover")) && (found = candidate(item.href)) != null) return found;
            }
            if (!opf.spine.isEmpty() && (found = candidate(opf.manifest.get(opf.spine.get(0)).href)) != null) return found;
            for (String path : pictures) if ((found = picture(path)) != null) return found;
            return null;
        }

        // Follow only one XHTML wrapper, including its inline SVG <image xlink:href>.
        private CoverData candidate(String href) throws IOException {
            String path = local(base, href);
            if (!pages.contains(path)) return picture(path);
            if (pageAttempts >= 4 || !tried.add(path) || archive.sizes.get(path) > 1024 * 1024) return null;
            pageAttempts++;
            HtmlHandler page = new HtmlHandler();
            try { parseContentXml(archive.readDisplay(path), page, path); }
            catch (IOException brokenPage) { return null; }
            String directory = directoryOf(path);
            for (String ref : page.imageReferences) {
                CoverData found = picture(local(directory, ref));
                if (found != null) return found;
            }
            return null;
        }

        private CoverData picture(String path) throws IOException {
            if (pictureAttempts >= 16 || !pictures.contains(path) || !tried.add(path)) return null;
            long size = archive.sizes.get(path);
            if (size < 3 || size > MAX_COVER_BYTES || size > remaining) return null;
            pictureAttempts++;
            remaining -= size;
            byte[] bytes = archive.readDisplay(path);
            String mime = imageSignature(bytes);
            return mime != null && decodable.test(bytes) ? new CoverData(mime, bytes) : null;
        }
    }

    private static String safeLower(String value) { return value == null ? "" : value.toLowerCase(Locale.ROOT); }

    private static final Set<String> RICH_TAGS = new HashSet<String>();
    static {
        Collections.addAll(RICH_TAGS, "p", "div", "section", "article", "h1", "h2", "h3", "h4", "h5", "h6",
                "span", "strong", "b", "em", "i", "u", "s", "small", "sub", "sup", "br", "hr", "blockquote", "pre", "code",
                "ul", "ol", "li", "dl", "dt", "dd", "figure", "figcaption", "table", "thead", "tbody", "tfoot", "tr", "th", "td", "ruby", "rt", "rp");
    }
    private static final Set<String> RICH_HIDDEN = new HashSet<String>();
    static { Collections.addAll(RICH_HIDDEN, "script", "iframe", "object", "embed", "audio", "form", "input", "button", "textarea", "select", "canvas", "math"); }

    private static final class RichHandler extends DefaultHandler {
        final IllustratedBook book;
        final String base;
        final Map<String, String> rules;
        final boolean applyBookCss;
        final boolean cjkSerifFallback;
        final HtmlHandler metadata;
        final StringBuilder result = new StringBuilder();
        final ArrayDeque<String> emitted = new ArrayDeque<String>();
        // CFI 结构路径：记录每个已输出元素的「兄弟序号」，用于生成 data-cfi
        final ArrayDeque<Integer> elementPath = new ArrayDeque<Integer>();
        final int[] siblingCounters = new int[64];
        final StringBuilder localCss = new StringBuilder();
        final StringBuilder stylesheet = new StringBuilder();
        final Set<String> loadedStyles = new HashSet<String>();
        int stylesheetBytes;
        boolean styleTooLarge;
        boolean styleIsCss;
        String styleMedia;
        // SAX sees <video> before its nested <source>, so nested sources are pre-scanned.
        final java.util.List<String> videoSources;
        int videoOrdinal;
        int depth, body = -1, hidden = -1, style = -1;
        int pageSvgDepth = -1;
        double pageSvgWidth, pageSvgHeight;
        RichHandler(IllustratedBook book, String base, Map<String, String> css, boolean applyBookCss,
                boolean cjkSerifFallback, boolean collectTitle, java.util.List<String> videoSources) {
            this.book = book; this.base = base; this.rules = new LinkedHashMap<String, String>(css);
            this.applyBookCss = applyBookCss;
            this.cjkSerifFallback = cjkSerifFallback;
            this.metadata = collectTitle ? new HtmlHandler(false) : null;
            this.videoSources = videoSources == null ? java.util.Collections.<String>emptyList() : videoSources;
        }

        /** 当前元素的结构路径字符串（兄弟序号，0 起），空路径用 0。 */
        private String cfiString() {
            StringBuilder path = new StringBuilder();
            int i = 0;
            for (int index : elementPath) {
                if (i++ > 0) path.append('/');
                path.append(index);
            }
            return path.length() == 0 ? "0" : path.toString();
        }

        private void appendCfi(int pathDepth) throws SAXException {
            append(" data-cfi=\"" + cfiString() + "\"");
        }

        private int pushElement() {
            int level = Math.min(elementPath.size(), siblingCounters.length - 1);
            int index = siblingCounters[level]++;
            elementPath.addLast(index);
            return level;
        }

        private void popElement() {
            if (!elementPath.isEmpty()) elementPath.removeLast();
        }
        @Override public void startElement(String uri, String local, String q, Attributes attributes) throws SAXException {
            if (metadata != null) metadata.startElement(uri, local, q, attributes);
            depth++;
            String name = element(local, q);
            if (hidden > 0) return;
            if (RICH_HIDDEN.contains(name)) { hidden = depth; return; }
            if ("style".equals(name)) {
                style = depth; localCss.setLength(0); styleTooLarge = false;
                String type = attributes.getValue("type");
                styleIsCss = type == null || "text/css".equals(baseMediaType(type));
                styleMedia = attributes.getValue("media");
                return;
            }
            if ("link".equals(name) && body < 0) {
                String rel = attributes.getValue("rel"), href = attributes.getValue("href");
                String type = attributes.getValue("type");
                if (applyBookCss && href != null && rel != null
                        && (" " + rel.toLowerCase(Locale.ROOT).trim() + " ").contains(" stylesheet ")
                        && (type == null || "text/css".equals(baseMediaType(type)))) linkedStyle(href, attributes.getValue("media"));
                return;
            }
            if ("body".equals(name)) {
                body = depth;
                pushElement();
                append("<div"); attributes(name, attributes); appendCfi(elementPath.size()); append(">");
                emitted.addLast("div");
                return;
            }
            if (body < 0 || style > 0) return;
            if ("svg".equals(name) && pageSvgDepth < 0) {
                double[] viewBox = pageViewBox(attributes);
                if (viewBox != null) {
                    pageSvgDepth = depth; pageSvgWidth = viewBox[0]; pageSvgHeight = viewBox[1];
                }
            }
            if ("video".equals(name)) {
                String src = attributes.getValue("src");
                if (src == null) src = attributes.getValue("href");
                if (src == null && videoOrdinal < videoSources.size()) src = videoSources.get(videoOrdinal);
                videoOrdinal++;
                String token = src == null ? null : book.videoToken(base, src);
                String posterToken = null;
                String poster = attributes.getValue("poster");
                if (poster != null && !poster.trim().isEmpty()) posterToken = book.imageToken(base, poster);
                pushElement();
                if (token != null) {
                    append("<div class=\"epub-video-card\" data-cfi=\"" + cfiString() + "\" data-epub-video=\"" + token + "\"");
                    if (posterToken != null) append(" data-poster=\"" + posterToken + "\"");
                    append(" data-duration=\"");
                    escape(attributes.getValue("duration") == null ? "视频" : attributes.getValue("duration"));
                    append("\" role=\"button\" tabindex=\"0\">");
                    if (posterToken != null) append("<img src=\"image/" + posterToken + "\" alt=\"视频封面\" loading=\"eager\" />");
                    append("<span class=\"epub-video-play\">▶</span><span class=\"epub-video-label\">");
                    String label = attributes.getValue("alt");
                    escape(label == null || label.trim().isEmpty() ? "播放视频" : label);
                    append("</span></div>");
                    append("<style>.epub-video-card{margin:1em 0;padding:0.75em;border:1px solid currentColor;border-radius:0.5em;text-align:center;cursor:pointer;display:flex;flex-direction:column;align-items:center;gap:0.4em}.epub-video-card img{max-width:100%;max-height:60vh}.epub-video-play{font-size:1.6em;line-height:1}.epub-video-label{font-size:0.9em}.epub-video-unavailable{opacity:0.7}</style>");
                } else {
                    append("<span class=\"epub-video-unavailable\" data-cfi=\"" + cfiString() + "\">[视频资源不可用]</span>");
                }
                emitted.addLast("");
                // Skip fallback text inside <source>/<video> (SAX sees these children after us).
                hidden = depth;
                return;
            }
            if ("img".equals(name) || "image".equals(name)) {
                String src = attributes.getValue("src");
                if (src == null) src = attributes.getValue("href");
                if (src == null) src = attributes.getValue("http://www.w3.org/1999/xlink", "href");
                String token = src == null ? null : book.imageToken(base, src);
                pushElement();
                if (token != null) {
                    append("<img data-cfi=\"" + cfiString() + "\" data-epub-preview=\"" + token + "\"");
                    if ("image".equals(name) && depth == pageSvgDepth + 1 && fillsPageSvg(attributes))
                        append(" data-epub-page-image=\"true\"");
                    attributes("img", attributes);
                    append(" src=\"image/" + token + "\" alt=\"");
                    escape(attributes.getValue("alt") == null ? "书内插图" : attributes.getValue("alt")); append("\" loading=\"eager\" />");
                } else {
                    append("<span class=\"epub-image-unavailable\" data-cfi=\"" + cfiString() + "\">");
                    escape(attributes.getValue("alt") == null ? "[图片不支持或不可用]" : "[" + attributes.getValue("alt") + "]"); append("</span>");
                }
                emitted.addLast(""); return;
            }
            if (RICH_TAGS.contains(name)) {
                pushElement();
                append("<" + name); attributes(name, attributes); appendCfi(elementPath.size()); append(">");
                emitted.addLast(name);
            } else {
                pushElement();
                emitted.addLast("");
            }
        }
        private void attributes(String name, Attributes attrs) throws SAXException {
            String id = attrs.getValue("id");
            if (id != null && id.matches("[\\p{L}\\p{N}_-]{1,100}")) { append(" id=\""); escape(id); append("\""); }
            String classes = attrs.getValue("class");
            StringBuilder keptClasses = new StringBuilder("body".equals(name) ? "epub-body" : "");
            if (classes != null && classes.length() <= 1000) for (String cls : classes.split("\\s+")) {
                if (!cls.matches("[\\p{L}\\p{N}_-]{1,100}")) continue;
                if (keptClasses.length() > 0) keptClasses.append(' ');
                keptClasses.append(cls);
            }
            if (keptClasses.length() > 0) { append(" class=\""); escape(keptClasses.toString()); append("\""); }
            StringBuilder all = new StringBuilder();
            if (applyBookCss) {
                String align = attrs.getValue("align");
                if (align != null) all.append(EpubStyles.declarations("text-align:" + align, book.resources(base), cjkSerifFallback));
                String inline = attrs.getValue("style");
                if (inline != null) all.append(EpubStyles.declarations(inline, book.resources(base), cjkSerifFallback));
            }
            // User rules retain the narrow external-CSS contract and win over author inline declarations.
            if (rules.containsKey(name)) all.append(rules.get(name));
            if (id != null && rules.containsKey("#" + id)) all.append(rules.get("#" + id));
            if (classes != null && classes.length() <= 1000) for (String cls : classes.split("\\s+")) {
                if (rules.containsKey("." + cls)) all.append(rules.get("." + cls));
                if (rules.containsKey(name + "." + cls)) all.append(rules.get(name + "." + cls));
            }
            if (all.length() > 0) { append(" style=\""); escape(all.toString()); append("\""); }
            if (applyBookCss && "img".equals(name)) { numberAttribute(attrs, "width", 10000); numberAttribute(attrs, "height", 10000); }
            if ("ol".equals(name)) numberAttribute(attrs, "start", 100000);
            if ("td".equals(name) || "th".equals(name)) { numberAttribute(attrs, "colspan", 50); numberAttribute(attrs, "rowspan", 50); }
        }
        private void linkedStyle(String reference, String media) {
            String path = book.stylesheetPath(base, reference);
            if (path == null || loadedStyles.size() >= 128 || !loadedStyles.add(path + '\n' + String.valueOf(media))) return;
            Long size = book.archive.sizes.get(path);
            if (size == null || stylesheetBytes + size > 2 * 1024 * 1024) {
                System.err.println("EPUB 章节样式总读取超过 2 MiB，跳过可选样式：" + path); return;
            }
            stylesheetBytes += size.intValue();
            try {
                String css = new String(book.archive.readDisplay(path), StandardCharsets.UTF_8);
                if (!css.isEmpty() && css.charAt(0) == '\uFEFF') css = css.substring(1);
                addStyles(css, directoryOf(path), media);
            } catch (IOException unavailable) { System.err.println("EPUB 可选样式不可用：" + path + "：" + unavailable.getMessage()); }
        }
        private void addStyles(String css, String resourceBase, String media) {
            if (!applyBookCss) return;
            String clean = EpubStyles.stylesheetForMedia(css, book.resources(resourceBase), media, cjkSerifFallback);
            if (stylesheet.length() + clean.length() <= 512 * 1024) stylesheet.append(clean);
            else System.err.println("EPUB 章节样式输出超过 512 KiB，跳过可选样式");
        }
        private void numberAttribute(Attributes attrs, String key, int max) throws SAXException {
            String value = attrs.getValue(key); if (value == null || !value.matches("[0-9]{1,6}")) return;
            int number = Integer.parseInt(value); if (number > 0 && number <= max) append(" " + key + "=\"" + number + "\"");
        }
        private double[] pageViewBox(Attributes attrs) {
            if (!"100%".equals(attrs.getValue("width")) || !"100%".equals(attrs.getValue("height"))
                    || attrs.getValue("transform") != null) return null;
            String preserve = attrs.getValue("preserveAspectRatio");
            if (preserve != null && !preserve.trim().matches("xMidYMid(?:\\s+meet)?")) return null;
            String value = attrs.getValue("viewBox");
            if (value == null || value.length() > 200) return null;
            String[] parts = value.trim().split("[\\s,]+");
            if (parts.length != 4) return null;
            double x = svgNumber(parts[0]), y = svgNumber(parts[1]);
            double width = svgNumber(parts[2]), height = svgNumber(parts[3]);
            if (x != 0 || y != 0 || !(width > 0) || !(height > 0)) return null;
            return new double[]{width, height};
        }
        private boolean fillsPageSvg(Attributes attrs) {
            if (attrs.getValue("transform") != null) return false;
            String preserve = attrs.getValue("preserveAspectRatio");
            if (preserve != null && !preserve.trim().matches("xMidYMid(?:\\s+meet)?")) return false;
            String x = attrs.getValue("x"), y = attrs.getValue("y");
            if (x != null && svgNumber(x) != 0 || y != null && svgNumber(y) != 0) return false;
            return svgNumber(attrs.getValue("width")) == pageSvgWidth
                    && svgNumber(attrs.getValue("height")) == pageSvgHeight;
        }
        private double svgNumber(String value) {
            if (value == null || value.length() > 40
                    || !value.matches("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]{1,3})?")) return Double.NaN;
            try {
                double number = Double.parseDouble(value);
                return Double.isFinite(number) && Math.abs(number) <= 1000000 ? number : Double.NaN;
            } catch (NumberFormatException invalid) { return Double.NaN; }
        }
        @Override public void characters(char[] chars, int start, int length) throws SAXException {
            if (metadata != null) metadata.characters(chars, start, length);
            if (hidden > 0) return;
            if (style > 0) {
                if (!styleTooLarge && localCss.length() + length <= 512 * 1024) localCss.append(chars, start, length);
                else { styleTooLarge = true; localCss.setLength(0); }
                return;
            }
            if (body > 0) escape(new String(chars, start, length));
        }
        @Override public void endElement(String uri, String local, String q) throws SAXException {
            if (metadata != null) metadata.endElement(uri, local, q);
            if (hidden > 0) { if (hidden == depth) hidden = -1; depth--; return; }
            if (style == depth) {
                if (!styleTooLarge && styleIsCss) addStyles(localCss.toString(), base, styleMedia);
                else if (styleTooLarge) System.err.println("EPUB 内嵌样式超过 512 KiB，跳过可选样式");
                style = -1; depth--; return;
            }
            if (body > 0) {
                String emittedName = emitted.removeLast();
                if (!emittedName.isEmpty() && !"br".equals(emittedName) && !"hr".equals(emittedName)) append("</" + emittedName + ">");
                popElement();
                if (body == depth) body = -1;
            }
            if (pageSvgDepth == depth) { pageSvgDepth = -1; pageSvgWidth = 0; pageSvgHeight = 0; }
            depth--;
        }
        void append(String value) throws SAXException {
            if (result.length() + value.length() > 4 * 1024 * 1024) throw new SAXException("EPUB 图文章节过大，请改用纯文字模式");
            result.append(value);
        }
        void escape(String value) throws SAXException {
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c == '&') append("&amp;"); else if (c == '<') append("&lt;"); else if (c == '>') append("&gt;");
                else if (c == '"') append("&quot;"); else append(String.valueOf(c));
            }
        }
    }

    /** Parse external CSS text into the same whitelisted rule map used by in-book CSS (§1.3). */
    public static Map<String, String> parseCss(String css) {
        Map<String, String> rules = new LinkedHashMap<String, String>();
        if (css != null) addCss(rules, css);
        return Collections.unmodifiableMap(rules);
    }

    private static void addCss(Map<String, String> rules, String css) {
        if (css.length() > 512 * 1024) return;
        css = css.replaceAll("(?s)/\\*.*?\\*/", "");
        Matcher blocks = Pattern.compile("([^{}]+)\\{([^{}]*)\\}").matcher(css);
        while (blocks.find() && rules.size() < 2000) {
            String value = safeCss(blocks.group(2)); if (value.isEmpty()) continue;
            for (String selector : blocks.group(1).split(",")) {
                selector = selector.trim();
                if (selector.matches("(?:[a-zA-Z][a-zA-Z0-9-]*)?(?:[.#][a-zA-Z_][a-zA-Z0-9_-]*)?") && !selector.isEmpty()) {
                    String previous = rules.get(selector);
                    String combined = (previous == null ? "" : previous) + value;
                    // Bound repeated declarations for a selector across many stylesheet entries.
                    if (combined.length() <= 4096) rules.put(selector, combined);
                }
            }
        }
    }
    private static String safeCss(String input) {
        if (input == null || input.length() > 16384) return "";
        StringBuilder safe = new StringBuilder();
        for (String declaration : input.split(";")) {
            int colon = declaration.indexOf(':'); if (colon < 0) continue;
            String key = declaration.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = declaration.substring(colon + 1).trim().toLowerCase(Locale.ROOT);
            boolean valid = false;
            if ("text-align".equals(key)) valid = value.matches("left|right|center|justify|start|end");
            else if ("font-style".equals(key)) valid = value.matches("normal|italic|oblique");
            else if ("font-weight".equals(key)) valid = value.matches("normal|bold|[1-9]00");
            else if ("text-decoration".equals(key)) valid = value.matches("none|underline|line-through");
            else if ("white-space".equals(key)) valid = value.matches("normal|pre-wrap|pre-line");
            else if ("vertical-align".equals(key)) valid = value.matches("baseline|sub|super|middle|top|bottom");
            else if ("font-size".equals(key)) valid = value.matches("small|smaller|medium|large|larger|[0-3](?:\\.[0-9]{1,2})?em|[5-9][0-9]%|1[0-9]{2}%|200%");
            else if ("line-height".equals(key)) valid = value.matches("normal|[1-3](?:\\.[0-9]{1,2})?");
            else if (key.matches("text-indent|margin-top|margin-bottom|margin-left|margin-right|padding-top|padding-bottom|letter-spacing"))
                valid = value.matches("0|[0-5](?:\\.[0-9]{1,2})?em|[0-9]{1,2}px");
            else if (key.matches("color|background-color"))
                valid = value.matches("#(?:[0-9a-f]{3}|[0-9a-f]{6})"
                    + "|rgb\\(\\s*\\d{1,3}\\s*,\\s*\\d{1,3}\\s*,\\s*\\d{1,3}\\s*\\)"
                    + "|transparent|currentcolor|inherit|initial"
                    + "|(?:black|white|gray|grey|red|green|blue|yellow|cyan|magenta|orange|purple|silver|gold)");
            else if ("font-family".equals(key))
                valid = value.matches("(?:serif|sans-serif|monospace|cursive|fantasy)"
                    + "(?:\\s*,\\s*(?:serif|sans-serif|monospace|cursive|fantasy|[a-z][a-z0-9 -]{0,24})){0,3}");
            else if ("border".equals(key))
                valid = value.matches("[0-9]{1,2}px\\s+(?:none|solid|dashed|dotted|double)\\s+"
                    + "(?:#[0-9a-f]{3,6}|[a-z]{3,12})");
            if (valid) safe.append(key).append(':').append(value).append(';');
            if (safe.length() > 4096) break;
        }
        return safe.toString();
    }

    /**
     * 恢复缺失的 manifest 项：
     * 1) 若 ZIP 内恰好存在唯一同名本地 HTML 文件，则自动补齐 manifest；
     * 2) 若存在多个同名候选（ambiguous），绝不猜测，直接拒绝；
     * 3) 若 ZIP 内完全不存在对应文件（悬空 itemref），仅当有效章节足够多（>= 10）且悬空占比 <= 5% 时
     *    跳过这些悬空项（兼容多看/Calibre 删章残留的空引用），否则拒绝导入。
     */
    private static void recoverSpine(Archive archive, PackageHandler opf, String opfPath) throws IOException {
        String base = directoryOf(opfPath);
        List<String> unresolved = new ArrayList<String>();
        List<String> dangling = new ArrayList<String>();
        boolean hasAmbiguous = false;
        for (String id : opf.spine) {
            checkpoint(archive.check);
            if (opf.manifest.containsKey(id)) continue;
            String candidate = null;
            boolean ambiguous = false;
            for (Map.Entry<String, ZipEntry> entry : archive.entries.entrySet()) {
                String path = entry.getKey();
                if (entry.getValue().isDirectory() || !path.startsWith(base)) continue;
                String leaf = path.substring(path.lastIndexOf('/') + 1);
                String lower = leaf.toLowerCase(Locale.ROOT);
                if (!(lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm"))) continue;
                String stem = leaf.substring(0, leaf.lastIndexOf('.'));
                if (!id.equals(stem) && !id.equals(leaf)) continue;
                if (candidate != null) { ambiguous = true; break; }
                candidate = path;
            }
            if (candidate != null && !ambiguous) {
                opf.manifest.put(id, new Item(localHref(candidate.substring(base.length())), "application/xhtml+xml", ""));
                System.err.println("OpenLeaf: EPUB 恢复缺失的 manifest 项 " + id + " -> " + candidate);
            } else {
                unresolved.add(id);
                if (ambiguous) hasAmbiguous = true;
                else dangling.add(id);
            }
        }
        if (!unresolved.isEmpty()) {
            int totalSpine = opf.spine.size();
            int validCount = totalSpine - unresolved.size();
            boolean allowSkipDangling = !hasAmbiguous
                    && dangling.size() == unresolved.size()
                    && validCount >= 10
                    && dangling.size() * 20 <= totalSpine;
            if (allowSkipDangling) {
                Set<String> drop = new HashSet<String>(dangling);
                opf.spine.removeIf(drop::contains);
                System.err.println("OpenLeaf: EPUB 跳过 " + dangling.size() + " 个无对应文件的悬空 spine 项：" + dangling);
            } else {
                throw new IOException("EPUB spine 引用了缺失的 manifest 项，无法唯一恢复：" + unresolved);
            }
        }
        // Archive.sizes contains measured stream lengths, never just the ZIP header claims.
        // Check all spine targets before import succeeds or a reader emits partial content.
        for (String id : opf.spine) {
            checkpoint(archive.check);
            Item item = opf.manifest.get(id);
            if (!isHtmlType(item.mediaType))
                throw new IOException("EPUB spine 含不支持的正文类型：" + item.mediaType);
            archive.requireReadable(resolvePath(base, item.href));
        }
        preflightOrphanSpine(archive, opf, opfPath);
    }

    /** 漫画转换同样使用实测展开大小、路径去重和取消检查，不把压缩包解压到文件系统。 */
    static final class Archive implements AutoCloseable {
        final ZipFile zip;
        final Map<String, ZipEntry> entries = new LinkedHashMap<String, ZipEntry>();
        final Map<String, Long> sizes = new HashMap<String, Long>();
        final Runnable check;
        final File file;
        boolean encryptionChecked;
        final List<String> orphanTargets = new ArrayList<String>();
        long referencedBytes;

        Archive(File file) throws IOException { this(file, null); }

        Archive(File file, Runnable check) throws IOException {
            this.check = check;
            this.file = file;
            checkpoint(check);
            zip = new ZipFile(file);
            boolean success = false;
            try {
                Enumeration<? extends ZipEntry> all = zip.entries();
                long total = 0;
                int count = 0;
                byte[] buffer = new byte[16384];
                while (all.hasMoreElements()) {
                    checkpoint(check);
                    ZipEntry entry = all.nextElement();
                    if (++count > MAX_ZIP_ENTRIES) throw new IOException("EPUB ZIP 条目数量超过上限");
                    String name = canonicalEntryName(entry.getName());
                    if (entries.put(name, entry) != null) throw new IOException("EPUB ZIP 存在重复路径：" + name);
                    if (entry.getSize() > MAX_EPUB_ENTRY_BYTES) throw new IOException("EPUB 单项展开超过 " + mib(MAX_EPUB_ENTRY_BYTES) + " 上限");
                    long size = 0;
                    // Inspect every entry, including unused images: never trust declared ZIP sizes alone.
                    try (InputStream in = zip.getInputStream(entry)) {
                        int n;
                        while (true) {
                            checkpoint(check);
                            n = in.read(buffer);
                            if (n == -1) break;
                            size += n;
                            total += n;
                            if (size > MAX_EPUB_ENTRY_BYTES) throw new IOException("EPUB 单项展开超过 " + mib(MAX_EPUB_ENTRY_BYTES) + " 上限");
                            if (total > MAX_EPUB_EXPANDED_BYTES) throw new IOException("EPUB 总展开大小超过 " + mib(MAX_EPUB_EXPANDED_BYTES) + " 上限");
                        }
                    }
                    sizes.put(name, size);
                }
                success = true;
            } finally {
                if (!success) zip.close();
            }
        }

        void requireReadable(String name) throws IOException {
            ZipEntry entry = entries.get(name);
            if (entry == null || entry.isDirectory()) throw new IOException("EPUB 缺少 ZIP 条目：" + name);
            Long size = sizes.get(name);
            if (size == null || size.longValue() > MAX_EPUB_READ_BYTES)
                throw new IOException("EPUB 资源读取超过 " + mib(MAX_EPUB_READ_BYTES) + " 上限：" + name);
        }

        byte[] read(String name) throws IOException {
            requireReadable(name);
            ZipEntry entry = entries.get(name);
            if (entry == null || entry.isDirectory()) throw new IOException("EPUB 缺少 ZIP 条目：" + name);
            referencedBytes += sizes.get(name).longValue();
            if (referencedBytes > MAX_EPUB_REFERENCED_BYTES) throw new IOException("EPUB 重复引用资源的总展开读取超过 " + mib(MAX_EPUB_REFERENCED_BYTES) + " 上限");
            try (InputStream in = zip.getInputStream(entry)) {
                byte[] bytes = readLimited(in, MAX_EPUB_READ_BYTES, "EPUB 资源读取超过 " + mib(MAX_EPUB_READ_BYTES) + " 上限", check);
                if (bytes.length != sizes.get(name).longValue()) throw new IOException("EPUB 文件在读取期间发生变化");
                return bytes;
            }
        }

        // Repeated viewing is not a cumulative import operation. Each access is bounded
        // against the already validated archive sizes, without exhausting the import budget.
        byte[] readDisplay(String name) throws IOException {
            ZipEntry entry=entries.get(name);
            if(entry==null||entry.isDirectory())throw new IOException("EPUB 缺少资源："+name);
            try(InputStream in=zip.getInputStream(entry)){
                byte[] bytes=readLimited(in, MAX_EPUB_READ_BYTES, "EPUB 资源读取超过 " + mib(MAX_EPUB_READ_BYTES) + " 上限", check);
                if(bytes.length!=sizes.get(name).longValue())throw new IOException("EPUB 资源读取期间发生变化");
                return bytes;
            }
        }

        void requireUnencryptedHeaders() throws IOException {
            try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
                long length = in.length(), eocd = -1;
                for (long pos = length - 22, min = Math.max(0, length - 65557); pos >= min; pos--) {
                    checkpoint(check);
                    in.seek(pos);
                    if (uint(in) == 0x06054b50L) {
                        in.seek(pos + 20);
                        if (pos + 22 + ushort(in) == length) { eocd = pos; break; }
                    }
                }
                if (eocd < 0) throw new IOException("EPUB DRM 检查无法确认 ZIP 目录");
                in.seek(eocd + 4);
                int disk = ushort(in), centralDisk = ushort(in), diskCount = ushort(in), count = ushort(in);
                long centralSize = uint(in), central = uint(in);
                if (disk != 0 || centralDisk != 0 || diskCount != count || count == 65535
                        || count != entries.size() || centralSize == 0xffffffffL || central == 0xffffffffL
                        || central + centralSize != eocd)
                    throw new IOException("EPUB DRM 检查不支持 ZIP64 或多卷/不确定目录");
                List<long[]> localSpans = new ArrayList<long[]>();
                long cursor = central;
                for (int i = 0; i < count; i++) {
                    checkpoint(check);
                    if (cursor + 46 > eocd) throw new IOException("EPUB DRM ZIP 目录截断");
                    in.seek(cursor);
                    if (uint(in) != 0x02014b50L) throw new IOException("EPUB DRM ZIP 目录无效");
                    in.seek(cursor + 8);
                    int flags = ushort(in), method = ushort(in);
                    in.seek(cursor + 16);
                    long crc = uint(in), compressed = uint(in), expanded = uint(in);
                    int nameSize = ushort(in), extraSize = ushort(in), commentSize = ushort(in), entryDisk = ushort(in);
                    in.seek(cursor + 42);
                    long local = uint(in);
                    long next = cursor + 46L + nameSize + extraSize + commentSize;
                    if ((flags & 0x2041) != 0 || entryDisk != 0 || compressed == 0xffffffffL
                            || expanded == 0xffffffffL || local == 0xffffffffL || next > eocd
                            || local + 30 > central || nameSize == 0)
                        throw new IOException("EPUB DRM 或不确定的 ZIP 文件头");
                    byte[] name = new byte[nameSize];
                    in.readFully(name);
                    checkZipExtra(in, extraSize);
                    in.seek(local);
                    if (uint(in) != 0x04034b50L) throw new IOException("EPUB DRM ZIP 本地文件头无效");
                    in.seek(local + 6);
                    int localFlags = ushort(in), localMethod = ushort(in);
                    in.seek(local + 14);
                    long localCrc = uint(in), localCompressed = uint(in), localExpanded = uint(in);
                    int localNameSize = ushort(in), localExtraSize = ushort(in);
                    if (localFlags != flags || localMethod != method || localNameSize != nameSize
                            || local + 30L + localNameSize + localExtraSize + compressed > central)
                        throw new IOException("EPUB DRM ZIP 文件头不一致");
                    byte[] localName = new byte[localNameSize];
                    in.readFully(localName);
                    if (!java.util.Arrays.equals(name, localName)) throw new IOException("EPUB DRM ZIP 路径不一致");
                    checkZipExtra(in, localExtraSize);
                    long end = local + 30L + localNameSize + localExtraSize + compressed;
                    if ((flags & 8) == 0) {
                        if (localCrc != crc || localCompressed != compressed || localExpanded != expanded)
                            throw new IOException("EPUB DRM ZIP 长度不一致");
                    } else {
                        if (end + 12 > central) throw new IOException("EPUB DRM ZIP 数据描述截断");
                        in.seek(end);
                        long descriptorCrc = uint(in);
                        if (descriptorCrc == 0x08074b50L) {
                            if (end + 16 > central) throw new IOException("EPUB DRM ZIP 数据描述截断");
                            descriptorCrc = uint(in); end += 4;
                        }
                        if (descriptorCrc != crc || uint(in) != compressed || uint(in) != expanded)
                            throw new IOException("EPUB DRM ZIP 数据描述不一致");
                        end += 12;
                    }
                    localSpans.add(new long[] { local, end });
                    cursor = next;
                }
                if (cursor != central + centralSize) throw new IOException("EPUB DRM ZIP 目录长度不一致");
                Collections.sort(localSpans, (a, b) -> Long.compare(a[0], b[0]));
                long end = 0;
                for (long[] span : localSpans) {
                    if (span[0] != end) throw new IOException("EPUB DRM ZIP 存在隐藏或重叠文件头");
                    end = span[1];
                }
                if (end != central || in.length() != length) throw new IOException("EPUB DRM ZIP 布局不确定");
            }
        }

        private static int ushort(RandomAccessFile in) throws IOException {
            int a = in.readUnsignedByte(), b = in.readUnsignedByte();
            return a | (b << 8);
        }
        private static long uint(RandomAccessFile in) throws IOException {
            return (long) ushort(in) | ((long) ushort(in) << 16);
        }
        private static void checkZipExtra(RandomAccessFile in, int length) throws IOException {
            long end = in.getFilePointer() + length;
            while (in.getFilePointer() < end) {
                if (end - in.getFilePointer() < 4) throw new IOException("EPUB DRM ZIP 扩展字段截断");
                int id = ushort(in), size = ushort(in);
                if (id == 1 || id == 0x9901 || in.getFilePointer() + size > end)
                    throw new IOException("EPUB DRM ZIP64/加密扩展或无效字段");
                in.seek(in.getFilePointer() + size);
            }
        }

        @Override public void close() throws IOException { zip.close(); }
    }

    private static String canonicalEntryName(String name) throws IOException {
        if (name.isEmpty() || name.startsWith("/") || name.indexOf('\\') >= 0 || hasUnsafeCharacters(name)) {
            throw new IOException("EPUB ZIP 路径不安全：" + name);
        }
        StringBuilder canonical = new StringBuilder();
        for (String part : name.split("/", -1)) {
            if ("..".equals(part)) throw new IOException("EPUB ZIP 路径穿越：" + name);
            if (part.isEmpty() || ".".equals(part)) continue;
            if (canonical.length() != 0) canonical.append('/');
            canonical.append(part);
        }
        if (canonical.length() == 0) {
            if (name.endsWith("/")) return ""; // A harmless explicit ZIP root directory.
            throw new IOException("EPUB ZIP 路径为空：" + name);
        }
        if (hasUnsafeCharacters(canonical.toString())) throw new IOException("EPUB ZIP 路径不安全：" + name);
        return canonical.toString();
    }

    /** Resolve URI references inside the archive, permitting parent paths only within the ZIP root. */
    static String resolvePath(String base, String reference) throws IOException {
        try {
            // Some otherwise readable EPUBs store literal spaces in ZIP names and href/full-path.
            // Escape only U+0020, before URI parsing: scheme/authority/query checks and the single
            // percent-decoding traversal check below still apply to the original reference.
            URI uri = new URI(reference.replace(" ", "%20").replace("|", "%7C"));
            if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawQuery() != null) {
                throw new IOException("EPUB 禁止外部或非本地资源路径：" + reference);
            }
            String path = uri.getPath(); // Decode percent escapes once, including encoded traversal and slashes.
            if (path == null || path.isEmpty() || path.startsWith("/") || path.indexOf('\\') >= 0 || hasUnsafeCharacters(path)) {
                throw new IOException("EPUB 资源路径不安全：" + reference);
            }
            ArrayDeque<String> parts = new ArrayDeque<String>();
            for (String part : base.split("/")) if (!part.isEmpty()) parts.addLast(part);
            for (String part : path.split("/", -1)) {
                if (part.isEmpty() || ".".equals(part)) continue;
                if ("..".equals(part)) {
                    if (parts.isEmpty()) throw new IOException("EPUB 资源路径穿越：" + reference);
                    parts.removeLast();
                } else {
                    parts.addLast(part);
                }
            }
            if (parts.isEmpty()) throw new IOException("EPUB 资源路径为空");
            StringBuilder result = new StringBuilder();
            for (String part : parts) {
                if (result.length() != 0) result.append('/');
                result.append(part);
            }
            if (hasUnsafeCharacters(result.toString())) throw new IOException("EPUB 资源路径不安全：" + reference);
            return result.toString();
        } catch (URISyntaxException e) {
            throw new IOException("EPUB 资源 URI 无效：" + reference, e);
        }
    }

    private static String localHref(String path) throws IOException {
        try { return new URI(null, null, path, null).toASCIIString(); }
        catch (URISyntaxException error) { throw new IOException("EPUB 资源 URI 无效：" + path, error); }
    }

    private static boolean hasUnsafeCharacters(String path) {
        // ZIP entries are archive keys, never filesystem extraction targets. Colons inside
        // a name are legal; an initial Windows drive prefix is still refused.
        if (path.length() >= 2 && ((path.charAt(0) >= 'A' && path.charAt(0) <= 'Z')
                || (path.charAt(0) >= 'a' && path.charAt(0) <= 'z')) && path.charAt(1) == ':') return true;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c < 32 || c == 127) return true;
        }
        return false;
    }

    static String directoryOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash + 1);
    }

    static void parseXml(byte[] bytes, DefaultHandler handler, String resourcePath) throws IOException {
        try { parseXml(bytes, handler); }
        catch (IOException error) { throw new IOException("EPUB 资源 " + resourcePath + "：" + error.getMessage(), error); }
    }

    static void parseContentXml(byte[] bytes, DefaultHandler handler, String resourcePath) throws IOException {
        try { parseContentXml(bytes, handler); }
        catch (IOException error) { throw new IOException("EPUB 资源 " + resourcePath + "：" + error.getMessage(), error); }
    }

    /** Metadata stays strict XML: never repair container, OPF, NCX or encryption documents. */
    private static void parseXml(byte[] bytes, DefaultHandler handler) throws IOException {
        parsePreparedXml(prepareXml(decodeXml(bytes), false), handler);
    }

    /** Only manifest-declared XHTML/HTML spine documents may use the controlled HTML fallback. */
    private static void parseContentXml(byte[] bytes, DefaultHandler handler) throws IOException {
        String xml = prepareXml(decodeXml(bytes), true);
        try {
            // Validate before delivering events: a failed SAX pass must not partially populate
            // either the plain-text or illustrated handler and duplicate text on retry.
            parsePreparedXml(xml, new DefaultHandler());
        } catch (IOException malformed) {
            if (!(malformed.getCause() instanceof SAXParseException)) throw malformed;
            xml = repairContentXml(xml);
        }
        parsePreparedXml(xml, handler);
    }

    private static void parsePreparedXml(String xml, DefaultHandler handler) throws IOException {
        try {
            // A Reader avoids reinterpreting an original encoding declaration after decoding.
            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setValidating(false);
            setFeature(factory, "http://javax.xml.XMLConstants/feature/secure-processing", true);
            setFeature(factory, "http://xml.org/sax/features/external-general-entities", false);
            setFeature(factory, "http://xml.org/sax/features/external-parameter-entities", false);
            setFeature(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            XMLReader reader = factory.newSAXParser().getXMLReader();
            try { reader.setProperty("http://javax.xml.XMLConstants/property/accessExternalDTD", ""); }
            catch (SAXException unsupported) { /* Android SAX may not expose JAXP 1.5 properties. */ }
            try { reader.setProperty("http://javax.xml.XMLConstants/property/accessExternalSchema", ""); }
            catch (SAXException unsupported) { /* DTD ban + rejecting resolver are mandatory guards. */ }
            reader.setEntityResolver((publicId, systemId) -> { throw new SAXException("禁止外部实体"); });
            reader.setContentHandler(new DefaultHandler() {
                private int depth;
                @Override public void startDocument() throws SAXException { handler.startDocument(); }
                @Override public void endDocument() throws SAXException { handler.endDocument(); }
                @Override public void startElement(String uri, String local, String q, Attributes attributes) throws SAXException {
                    if (++depth > 256) throw new SAXException("EPUB XML 嵌套过深");
                    handler.startElement(uri, local, q, attributes);
                }
                @Override public void endElement(String uri, String local, String q) throws SAXException {
                    handler.endElement(uri, local, q);
                    depth--;
                }
                @Override public void characters(char[] chars, int start, int length) throws SAXException {
                    handler.characters(chars, start, length);
                }
            });
            reader.setErrorHandler(handler);
            reader.parse(new InputSource(new java.io.StringReader(xml)));
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("EPUB XML 解析失败：" + e.getMessage(), e);
        }
    }

    private static String prepareXml(String xml, boolean content) throws IOException {
        StringBuilder result = new StringBuilder(xml.length());
        int index = 0;
        while (index < xml.length()) {
            String terminator = null;
            if (xml.startsWith("<!--", index)) terminator = "-->";
            else if (xml.startsWith("<![CDATA[", index)) terminator = "]]>";
            else if (xml.startsWith("<?", index)) terminator = "?>";
            if (terminator != null) {
                int end = xml.indexOf(terminator, index + 2);
                if (end < 0) throw new IOException("EPUB XML 注释或 CDATA 未闭合");
                end += terminator.length();
                result.append(xml, index, end);
                index = end;
                continue;
            }
            // Only declaration patterns start with "<!". Ordinary tags need no regex matchers.
            if (xml.startsWith("<!", index)) {
                Matcher simple = SIMPLE_HTML_DOCTYPE.matcher(xml).region(index, xml.length());
                if (simple.lookingAt()) {
                    index = simple.end();
                    continue;
                }
                Matcher standard = STANDARD_XHTML_DOCTYPE.matcher(xml).region(index, xml.length());
                if (standard.lookingAt()) {
                    // Recognize but never fetch standard XHTML DTD identifiers used by EPUB 2.
                    index = standard.end();
                    continue;
                }
                Matcher ncx = STANDARD_NCX_DOCTYPE.matcher(xml).region(index, xml.length());
                if (ncx.lookingAt()) {
                    // Recognize legacy NCX metadata declarations without fetching them.
                    index = ncx.end();
                    continue;
                }
                if (DECLARATION.matcher(xml).region(index, xml.length()).lookingAt()) {
                    throw new IOException("EPUB XML 禁止 DTD、外部实体及实体声明");
                }
            }
            if (content && xml.charAt(index) == '&') {
                Matcher entity = HTML_ENTITY.matcher(xml).region(index, xml.length());
                if (entity.lookingAt() && ENTITIES.containsKey(entity.group(1))) {
                    result.append(ENTITIES.get(entity.group(1)));
                    index = entity.end();
                    continue;
                }
            }
            result.append(xml.charAt(index++));
        }
        return result.toString();
    }

    /**
     * Bounded, deliberately small HTML repair, not a general XML recovery parser. It balances
     * crossed/missing end tags, HTML optional paragraph/list/cell ends, void elements and quoted
     * or unquoted HTML attributes. An explicit html/body envelope is required. Declarations were
     * already checked by prepareXml; unknown entities, invalid names/namespaces and invalid XML
     * characters still fail the final secure SAX pass. No fetch, DTD expansion or DOM is involved.
     */
    private static String repairContentXml(String xml) throws IOException {
        StringBuilder out = new StringBuilder(xml.length());
        ArrayDeque<String> stack = new ArrayDeque<String>();
        boolean html = false, body = false;
        int index = 0;
        while (index < xml.length()) {
            if (out.length() > MAX_EPUB_RECOVERED_CHARS) throw new IOException("EPUB 正文修复结果过大");
            String raw = stack.peekLast();
            String rawName = raw == null ? "" : element(null, raw);
            if ("script".equals(rawName) || "style".equals(rawName)) {
                // Raw-text content cannot manufacture markup or escape a hidden script. Only
                // its matching end tag terminates it, including when it contains '<' or '&'.
                int end = rawTextEnd(xml, index, raw);
                appendContentText(out, xml, index, end < 0 ? xml.length() : end, true);
                index = end < 0 ? xml.length() : end;
                if (end < 0) break;
            }
            if (xml.charAt(index) != '<') {
                int end = xml.indexOf('<', index);
                if (end < 0) end = xml.length();
                appendContentText(out, xml, index, end, false);
                index = end;
                continue;
            }
            String terminator = xml.startsWith("<!--", index) ? "-->"
                    : xml.startsWith("<![CDATA[", index) ? "]]>" : xml.startsWith("<?", index) ? "?>" : null;
            if (terminator != null) {
                int end = xml.indexOf(terminator, index + 2);
                if (end < 0) throw new IOException("EPUB XML 注释或 CDATA 未闭合");
                end += terminator.length();
                if ((long) out.length() + end - index > MAX_EPUB_RECOVERED_CHARS)
                    throw new IOException("EPUB 正文修复结果过大");
                out.append(xml, index, end);
                index = end;
                continue;
            }
            int start = index + 1;
            boolean closing = start < xml.length() && xml.charAt(start) == '/';
            if (closing) start++;
            int nameEnd = start;
            while (nameEnd < xml.length() && contentNameChar(xml.charAt(nameEnd))) nameEnd++;
            if (nameEnd == start || !contentNameStart(xml.charAt(start))) {
                if (start < xml.length() && xml.charAt(start) == '!') throw new IOException("EPUB 正文含不支持的声明");
                out.append("&lt;"); index++; continue;
            }
            int end = contentTagEnd(xml, nameEnd);
            String name = xml.substring(start, nameEnd).toLowerCase(Locale.ROOT);
            String local = element(null, name);
            if (closing) {
                if (!xml.substring(nameEnd, end).trim().isEmpty()) throw new IOException("EPUB 正文结束标签无效");
                if (stack.contains(name)) closeContentThrough(out, stack, name);
            } else {
                if (!html) {
                    if (!"html".equals(local)) throw new IOException("EPUB 正文修复需要 html/body 结构");
                    html = true;
                }
                if ("body".equals(local)) {
                    if (body || contentAncestor(stack, "html") == null) throw new IOException("EPUB 正文 body 结构无效");
                    body = true;
                    String head = contentAncestor(stack, "head");
                    if (head != null) closeContentThrough(out, stack, head);
                }
                closeOptionalContent(out, stack, local);
                int limit = end;
                while (limit > nameEnd && Character.isWhitespace(xml.charAt(limit - 1))) limit--;
                boolean empty = limit > nameEnd && xml.charAt(limit - 1) == '/';
                if (empty) limit--;
                out.append('<').append(name);
                appendContentAttributes(out, xml, nameEnd, limit);
                if (empty || HTML_VOID.contains(local)) out.append("/>");
                else {
                    if (stack.size() >= 256) throw new IOException("EPUB XML 嵌套过深");
                    out.append('>'); stack.addLast(name);
                }
            }
            index = end + 1;
        }
        if (!html || !body) throw new IOException("EPUB 正文修复需要 html/body 结构");
        while (!stack.isEmpty()) out.append("</").append(stack.removeLast()).append('>');
        if (out.length() > MAX_EPUB_RECOVERED_CHARS) throw new IOException("EPUB 正文修复结果过大");
        return out.toString();
    }

    private static int rawTextEnd(String xml, int start, String name) {
        for (int index = xml.indexOf("</", start); index >= 0; index = xml.indexOf("</", index + 2)) {
            int end = index + 2 + name.length();
            if (end < xml.length() && xml.regionMatches(true, index + 2, name, 0, name.length())
                    && (xml.charAt(end) == '>' || Character.isWhitespace(xml.charAt(end)))) return index;
        }
        return -1;
    }

    private static int contentTagEnd(String xml, int start) throws IOException {
        char quote = 0;
        for (int index = start; index < xml.length() && index - start <= 65536; index++) {
            char c = xml.charAt(index);
            if (quote != 0) { if (c == quote) quote = 0; }
            else if (c == '\'' || c == '"') quote = c;
            else if (c == '>') return index;
            else if (c == '<') throw new IOException("EPUB 正文标签未闭合");
        }
        throw new IOException("EPUB 正文标签未闭合或过长");
    }

    private static boolean contentNameStart(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '_';
    }

    private static boolean contentNameChar(char c) {
        return contentNameStart(c) || c >= '0' && c <= '9' || c == ':' || c == '-' || c == '.';
    }

    private static void appendContentAttributes(StringBuilder out, String xml, int index, int end) throws IOException {
        Set<String> names = new HashSet<String>();
        while (index < end) {
            while (index < end && Character.isWhitespace(xml.charAt(index))) index++;
            if (index == end) break;
            int start = index;
            if (!contentNameStart(xml.charAt(index))) throw new IOException("EPUB 正文属性名称无效");
            while (index < end && contentNameChar(xml.charAt(index))) index++;
            String name = xml.substring(start, index).toLowerCase(Locale.ROOT);
            if (!names.add(name)) throw new IOException("EPUB 正文属性重复");
            while (index < end && Character.isWhitespace(xml.charAt(index))) index++;
            String value = name; // HTML boolean attribute.
            if (index < end && xml.charAt(index) == '=') {
                index++;
                while (index < end && Character.isWhitespace(xml.charAt(index))) index++;
                if (index == end) throw new IOException("EPUB 正文属性缺少值");
                char quote = xml.charAt(index);
                if (quote == '\'' || quote == '"') {
                    start = ++index;
                    while (index < end && xml.charAt(index) != quote) index++;
                    if (index == end) throw new IOException("EPUB 正文属性未闭合");
                    value = xml.substring(start, index++);
                } else {
                    start = index;
                    while (index < end && !Character.isWhitespace(xml.charAt(index))) index++;
                    value = xml.substring(start, index);
                    if (value.indexOf('<') >= 0 || value.indexOf('"') >= 0 || value.indexOf('\'') >= 0 || value.indexOf('=') >= 0)
                        throw new IOException("EPUB 正文属性值无效");
                }
            }
            out.append(' ').append(name).append("=\"");
            appendContentText(out, value, 0, value.length(), false);
            out.append('"');
        }
    }

    private static void appendContentText(StringBuilder out, String text, int start, int end, boolean raw) throws IOException {
        for (int index = start; index < end; index++) {
            // Check before entity escaping can amplify a raw script/style or attribute value.
            if (out.length() + 6 > MAX_EPUB_RECOVERED_CHARS) throw new IOException("EPUB 正文修复结果过大");
            char c = text.charAt(index);
            if (c == '<') out.append("&lt;");
            else if (c == '"') out.append("&quot;");
            else if (c == '&' && (raw || index + 1 == end
                    || !(text.charAt(index + 1) == '#' || contentNameStart(text.charAt(index + 1))))) out.append("&amp;");
            else out.append(c);
        }
    }

    private static void closeContentThrough(StringBuilder out, ArrayDeque<String> stack, String name) {
        String current;
        do { current = stack.removeLast(); out.append("</").append(current).append('>'); }
        while (!current.equals(name));
    }

    private static String contentAncestor(ArrayDeque<String> stack, String local) {
        java.util.Iterator<String> parents = stack.descendingIterator();
        while (parents.hasNext()) {
            String parent = parents.next();
            if (local.equals(element(null, parent))) return parent;
        }
        return null;
    }

    private static void closeOptionalContent(StringBuilder out, ArrayDeque<String> stack, String name) {
        String paragraph = BLOCKS.contains(name) ? contentAncestor(stack, "p") : null;
        if (paragraph != null) closeContentThrough(out, stack, paragraph);
        String optional = "li".equals(name) ? "li" : "dt".equals(name) || "dd".equals(name) ? "dt dd"
                : "tr".equals(name) ? "tr" : "td".equals(name) || "th".equals(name) ? "td th"
                : name.matches("h[1-6]") ? "h1 h2 h3 h4 h5 h6" : null;
        if (optional == null) return;
        java.util.Iterator<String> parents = stack.descendingIterator();
        while (parents.hasNext()) {
            String parent = parents.next();
            String local = element(null, parent);
            if ((" " + optional + " ").contains(" " + local + " ")) { closeContentThrough(out, stack, parent); return; }
            if ("body".equals(local) || "html".equals(local) || "ul".equals(local) || "ol".equals(local)
                    || "dl".equals(local) || "table".equals(local) || "tr".equals(local)) return;
        }
    }

    private static void setFeature(SAXParserFactory factory, String feature, boolean enabled) {
        try { factory.setFeature(feature, enabled); }
        catch (Exception unsupported) { /* XML preflight and entity resolver still fail closed. */ }
    }

    private static String decodeXml(byte[] bytes) throws IOException {
        if (hasPrefix(bytes, 0xFF, 0xFE)) return decode(bytes, 2, StandardCharsets.UTF_16LE);
        if (hasPrefix(bytes, 0xFE, 0xFF)) return decode(bytes, 2, StandardCharsets.UTF_16BE);
        if (bytes.length >= 4 && bytes[0] == 0 && bytes[1] == '<' && bytes[2] == 0 && bytes[3] == '?') {
            return decode(bytes, 0, StandardCharsets.UTF_16BE);
        }
        if (bytes.length >= 4 && bytes[0] == '<' && bytes[1] == 0 && bytes[2] == '?' && bytes[3] == 0) {
            return decode(bytes, 0, StandardCharsets.UTF_16LE);
        }
        int offset = hasPrefix(bytes, 0xEF, 0xBB, 0xBF) ? 3 : 0;
        String prefix = new String(bytes, offset, Math.min(bytes.length - offset, 512), StandardCharsets.ISO_8859_1);
        Matcher encoding = XML_ENCODING.matcher(prefix);
        Charset charset = StandardCharsets.UTF_8;
        if (encoding.find()) {
            try { charset = Charset.forName(encoding.group(1)); }
            catch (IllegalArgumentException e) { throw new IOException("EPUB XML 编码不支持", e); }
        }
        return decode(bytes, offset, charset);
    }

    /** Nested-video sources are needed before SAX reaches the <video> tag; scan the raw XHTML. */
    private static java.util.List<String> preScanVideoSources(byte[] chapterBytes) {
        String text = new String(chapterBytes, java.nio.charset.StandardCharsets.UTF_8);
        java.util.regex.Matcher videos = java.util.regex.Pattern
                .compile("<video\\b[^>]*>", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text);
        java.util.List<String> sources = new java.util.ArrayList<String>();
        while (videos.find()) {
            int close = text.indexOf("</video>", videos.end());
            String block = text.substring(videos.end(), close < 0 ? text.length() : close);
            java.util.regex.Matcher source = java.util.regex.Pattern
                    .compile("<source\\b[^>]*\\bsrc\\s*=\\s*([\"'])(.*?)\\1", java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL)
                    .matcher(block);
            sources.add(source.find() ? xmlUnescape(source.group(2)) : null);
        }
        return sources;
    }

    private static String xmlUnescape(String value) {
        return value == null ? null : value.replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">");
    }

    private static String element(String localName, String qName) {
        String name = localName == null || localName.isEmpty() ? qName : localName;
        int colon = name.indexOf(':');
        return (colon < 0 ? name : name.substring(colon + 1)).toLowerCase(Locale.ROOT);
    }

    private static final class ContainerHandler extends DefaultHandler {
        String rootfile;
        boolean preferred;
        @Override public void startElement(String uri, String local, String q, Attributes a) {
            if ("rootfile".equals(element(local, q))) {
                String path = a.getValue("full-path");
                boolean opf = "application/oebps-package+xml".equals(a.getValue("media-type"));
                if (path != null && !path.isEmpty() && (rootfile == null || opf && !preferred)) {
                    rootfile = path;
                    preferred = opf;
                }
            }
        }
    }

    static final class Item {
        final String href;
        final String mediaType;
        final String properties;
        Item(String href, String mediaType, String properties) {
            this.href = href; this.mediaType = mediaType; this.properties = properties;
        }
    }

    /** 漫画的书脊允许直接指向图片；只有此入口跳过非线性附录，普通电子书仍按原策略校验。 */
    static PackageHandler comicPackage(Archive archive) throws IOException {
        checkEncryption(archive);
        if (!archive.orphanTargets.isEmpty()) throw new IOException("不支持转换含加密声明的 EPUB");
        ContainerHandler container = new ContainerHandler();
        parseXml(archive.read("META-INF/container.xml"), container, "META-INF/container.xml");
        if (container.rootfile == null) throw new IOException("EPUB container.xml 缺少 OPF 路径");
        String path = resolvePath("", container.rootfile);
        PackageHandler opf = new PackageHandler();
        opf.comicBase = directoryOf(path);
        parseXml(archive.read(path), opf, path);
        if (opf.spine.isEmpty()) throw new IOException("EPUB 缺少阅读顺序 spine");
        return opf;
    }

    static final class PackageHandler extends DefaultHandler {
        String comicBase;
        final StringBuilder authors = new StringBuilder();
        private final StringBuilder creator = new StringBuilder();
        private int creatorDepth = -1;
        final Map<String, Item> manifest = new LinkedHashMap<String, Item>();
        final List<String> spine = new ArrayList<String>();
        final StringBuilder title = new StringBuilder();
        int depth;
        int metadataDepth = -1;
        int manifestDepth = -1;
        int spineDepth = -1;
        int titleDepth = -1;
        boolean hasTitle;
        String ncxId;
        String coverMetaId;
        String guideCoverHref;
        @Override public void startElement(String uri, String local, String q, Attributes a) throws SAXException {
            depth++;
            String name = element(local, q);
            if ("metadata".equals(name)) metadataDepth = depth;
            if (comicBase != null && metadataDepth > 0 && "creator".equals(name)) {
                creatorDepth = depth;
                creator.setLength(0);
            }
            if ("manifest".equals(name)) manifestDepth = depth;
            if ("spine".equals(name)) {
                spineDepth = depth;
                ncxId = a.getValue("toc");
            }
            if (metadataDepth > 0 && "title".equals(name) && !hasTitle) {
                titleDepth = depth;
                hasTitle = true;
            }
            if (metadataDepth > 0 && "meta".equals(name) && "cover".equals(a.getValue("name")))
                coverMetaId = a.getValue("content");
            if ("reference".equals(name) && "cover".equals(a.getValue("type")))
                guideCoverHref = a.getValue("href");
            if (manifestDepth > 0 && "item".equals(name)) {
                String id = a.getValue("id"), href = a.getValue("href"), declaredType = a.getValue("media-type");
                if (id == null || id.isEmpty() || href == null || href.isEmpty()) {
                    throw new SAXException("manifest 项缺少 id 或 href");
                }
                String type = baseMediaType(declaredType);
                String inferred = inferMediaType(href);
                if (type.isEmpty()) {
                    type = inferred == null ? "application/octet-stream" : inferred;
                } else if ("application/octet-stream".equals(type) && inferred != null
                        && (isHtmlType(inferred) || "text/css".equals(inferred) || rasterMime(inferred) != null)) {
                    // A generic declaration can be recovered for document, stylesheet and raster
                    // resources. Keep generic font declarations generic: a .ttf suffix alone must
                    // not make a resource eligible for a CSS font URL.
                    type = inferred;
                }
                Item previous = manifest.get(id);
                String properties = a.getValue("properties");
                if (previous != null) {
                    if (!href.equals(previous.href) || !type.equals(previous.mediaType)
                            || !java.util.Objects.equals(properties, previous.properties))
                        throw new SAXException("manifest id 重复且定义冲突：" + id);
                    // An identical duplicate contributes no new resource or reading-order item.
                } else manifest.put(id, new Item(href, type, properties));
                if (manifest.size() > MAX_ZIP_ENTRIES) throw new SAXException("manifest 项过多");
            }
            if (spineDepth > 0 && "itemref".equals(name)) {
                if (comicBase != null && "no".equalsIgnoreCase(a.getValue("linear"))) return;
                String id = a.getValue("idref");
                if (id == null || id.isEmpty()) throw new SAXException("spine 项缺少 idref");
                spine.add(id);
                if (spine.size() > MAX_EPUB_CHAPTERS)
                    throw new SAXException("EPUB 章节数超过 " + MAX_EPUB_CHAPTERS + " 上限");
            }
        }
        @Override public void characters(char[] ch, int start, int length) {
            if (titleDepth > 0) title.append(ch, start, length);
            if (creatorDepth > 0 && creator.length() < 512)
                creator.append(ch, start, Math.min(length, 512 - creator.length()));
        }
        @Override public void endElement(String uri, String local, String q) {
            if (depth == creatorDepth) {
                String value = boundedTitle(creator.toString());
                if (!value.isEmpty() && authors.length() + value.length() + (authors.length() == 0 ? 0 : 2) <= 512) {
                    if (authors.length() > 0) authors.append(", ");
                    authors.append(value);
                }
                creatorDepth = -1;
            }
            if (depth == titleDepth) titleDepth = -1;
            if (depth == metadataDepth) metadataDepth = -1;
            if (depth == manifestDepth) manifestDepth = -1;
            if (depth == spineDepth) spineDepth = -1;
            depth--;
        }
    }

    private static final class EncryptionHandler extends DefaultHandler {
        int records, depth, recordDepth = -1, cipherDepth = -1;
        int methods, references, cipherData, values, keyInfos, retrievals, keyNames, valueChars;
        boolean invalid, key;
        String algorithm, target;
        final List<String> path = new ArrayList<String>();
        final Set<String> keyIds = new HashSet<String>();
        final List<String> keyReferences = new ArrayList<String>();
        final List<String> unsupportedTargets = new ArrayList<String>();
        @Override public void startElement(String uri, String local, String q, Attributes a) throws SAXException {
            String name = element(local, q);
            String parent = path.isEmpty() ? "" : path.get(path.size() - 1);
            path.add(name); depth++;
            if (depth == 1) { if (!"encryption".equals(name)) invalid = true; return; }
            if ("encrypteddata".equals(name) || "encryptedkey".equals(name)) {
                if (depth != 2 || recordDepth >= 0) invalid = true;
                recordDepth = depth; key = "encryptedkey".equals(name);
                methods = references = cipherData = values = keyInfos = retrievals = keyNames = valueChars = 0;
                algorithm = target = null; cipherDepth = -1;
                if (++records > MAX_ZIP_ENTRIES) throw new SAXException("EPUB 加密声明数量超过上限");
                if (key) {
                    String id = a.getValue("Id");
                    if (id == null || !id.matches("[A-Za-z_][A-Za-z0-9_.-]{0,255}") || !keyIds.add(id)) invalid = true;
                }
            } else if ("encryptionmethod".equals(name)) {
                if (recordDepth < 0 || depth != recordDepth + 1 || ++methods != 1) invalid = true;
                algorithm = a.getValue("Algorithm");
                if (algorithm == null || algorithm.isEmpty()) invalid = true;
            } else if ("cipherdata".equals(name)) {
                if (recordDepth < 0 || depth != recordDepth + 1 || ++cipherData != 1) invalid = true;
                cipherDepth = depth;
            } else if ("cipherreference".equals(name)) {
                if (key || recordDepth < 0 || cipherDepth != depth - 1 || ++references != 1) invalid = true;
                target = a.getValue("URI");
            } else if ("ciphervalue".equals(name)) {
                if (!key || cipherDepth != depth - 1 || ++values != 1) invalid = true;
            } else if ("keyinfo".equals(name)) {
                if (recordDepth < 0 || depth != recordDepth + 1 || ++keyInfos != 1) invalid = true;
            } else if ("keyname".equals(name)) {
                if (!key || !"keyinfo".equals(parent) || depth != recordDepth + 2 || ++keyNames != 1) invalid = true;
            } else if ("retrievalmethod".equals(name)) {
                if (key || !"keyinfo".equals(parent) || depth != recordDepth + 2 || ++retrievals != 1) invalid = true;
                String ref = a.getValue("URI"), type = a.getValue("Type");
                if (ref == null || !ref.matches("#[A-Za-z_][A-Za-z0-9_.-]{0,255}")
                        || (type != null && !type.equals("http://www.w3.org/2001/04/xmlenc#EncryptedKey"))) invalid = true;
                else keyReferences.add(ref.substring(1));
            } else invalid = true;
        }
        @Override public void characters(char[] ch, int start, int length) throws SAXException {
            if (!path.isEmpty() && "ciphervalue".equals(path.get(path.size() - 1))) {
                valueChars += length;
                if (valueChars > 65536) throw new SAXException("EPUB 密钥元数据超过上限");
            }
        }
        @Override public void endElement(String uri, String local, String q) {
            String name = element(local, q);
            if ("encrypteddata".equals(name) || "encryptedkey".equals(name)) {
                if (depth != recordDepth || methods != 1) invalid = true;
                if (key) {
                    if (cipherData != 1 || values != 1 || valueChars == 0 || references != 0) invalid = true;
                } else {
                    boolean supported = "http://www.idpf.org/2008/embedding".equals(algorithm)
                            || "http://ns.adobe.com/pdf/enc#RC".equals(algorithm);
                    // Legacy font obfuscation may omit a target; unsupported data may never do so.
                    if (!supported) {
                        if (references != 1 || target == null || target.isEmpty()) invalid = true;
                        else unsupportedTargets.add(target);
                    }
                }
                recordDepth = -1;
            }
            if (depth == cipherDepth) cipherDepth = -1;
            path.remove(path.size() - 1); depth--;
        }
        @Override public void endDocument() {
            if (!keyIds.containsAll(keyReferences)) invalid = true;
            // Key material is metadata only: never decrypt, fetch or evaluate it.
            if (!keyIds.isEmpty() && unsupportedTargets.isEmpty()) invalid = true;
        }
    }

    private static final Set<String> BLOCKS = new HashSet<String>();
    static {
        Collections.addAll(BLOCKS, "p", "div", "section", "article", "blockquote", "pre", "li", "ul", "ol",
                "h1", "h2", "h3", "h4", "h5", "h6", "tr", "table", "dl", "dt", "dd", "hr");
    }

    private static final class HtmlHandler extends DefaultHandler {
        private final boolean collectBody;
        HtmlHandler() { this(true); }
        HtmlHandler(boolean collectBody) { this.collectBody = collectBody; }
        final StringBuilder text = new StringBuilder();
        final StringBuilder title = new StringBuilder();
        final StringBuilder heading = new StringBuilder();
        final List<String> imageReferences = new ArrayList<String>();
        int depth;
        int bodyDepth = -1;
        int hiddenDepth = -1;
        int titleDepth = -1;
        int headingDepth = -1;
        boolean foundHeading;
        @Override public void startElement(String uri, String local, String q, Attributes a) throws SAXException {
            depth++;
            if (depth > 256) throw new SAXException("EPUB XML 嵌套过深");
            String name = element(local, q);
            if (hiddenDepth > 0) return;
            if ("script".equals(name) || "style".equals(name)) { hiddenDepth = depth; return; }
            if ("body".equals(name)) bodyDepth = depth;
            if ("title".equals(name) && bodyDepth < 0) titleDepth = depth;
            if (bodyDepth > 0) {
                if(collectBody && ("img".equals(name)||"image".equals(name))){
                    String src=a.getValue("src");if(src==null)src=a.getValue("href");
                    if(src==null)src=a.getValue("http://www.w3.org/1999/xlink","href");
                    if(src!=null&&imageReferences.size()<MAX_ZIP_ENTRIES)imageReferences.add(src);
                }
                if (BLOCKS.contains(name)) newline(2);
                else if ("br".equals(name)) newline(1);
                else if ("td".equals(name) || "th".equals(name)) space(text);
                if (!foundHeading && name.matches("h[1-6]")) {
                    foundHeading = true;
                    headingDepth = depth;
                }
            }
        }
        @Override public void characters(char[] ch, int start, int length) {
            if (hiddenDepth > 0) return;
            if (titleDepth > 0) appendCollapsed(title, ch, start, length);
            if (bodyDepth > 0) {
                if (collectBody) appendCollapsed(text, ch, start, length);
                if (headingDepth > 0) appendCollapsed(heading, ch, start, length);
            }
        }
        @Override public void endElement(String uri, String local, String q) {
            String name = element(local, q);
            if (hiddenDepth == depth) hiddenDepth = -1;
            else if (hiddenDepth < 0 && bodyDepth > 0 && BLOCKS.contains(name)) newline(2);
            if (headingDepth == depth) headingDepth = -1;
            if (titleDepth == depth) titleDepth = -1;
            if (bodyDepth == depth) bodyDepth = -1;
            depth--;
        }
        void newline(int count) {
            if (!collectBody) return;
            while (text.length() > 0 && text.charAt(text.length() - 1) == ' ') text.setLength(text.length() - 1);
            if (text.length() == 0) return;
            int existing = 0;
            for (int i = text.length() - 1; i >= 0 && text.charAt(i) == '\n'; i--) existing++;
            while (existing++ < count) text.append('\n');
        }
        String plainText() { return trimWhitespace(text.toString()); }
    }

    private static void appendCollapsed(StringBuilder out, char[] chars, int start, int length) {
        for (int i = start; i < start + length; i++) {
            char c = chars[i];
            if (Character.isWhitespace(c) || c == '\u00a0' || c == '\u3000') space(out);
            else out.append(c);
        }
    }

    private static void space(StringBuilder out) {
        if (out.length() > 0) {
            char last = out.charAt(out.length() - 1);
            if (last != ' ' && last != '\n') out.append(' ');
        }
    }

    private static void appendChapters(List<Chapter> result, String title, String content) throws IOException {
        appendChapters(result, title, content, -1, MAX_TEXT_CHAPTERS, MAX_TEXT_CHAPTERS);
    }

    private static void appendChapters(List<Chapter> result, String title, String content, int spineIndex) throws IOException {
        appendChapters(result, title, content, spineIndex, MAX_EPUB_CHAPTERS, MAX_EPUB_CHAPTERS);
    }

    private static void appendChapters(List<Chapter> result, String title, String content, int spineIndex,
                                       int chapterBudget, int chapterLimit) throws IOException {
        content = trimWhitespace(content);
        if (content.isEmpty()) return;
        if (chapterBudget < 0) throw new IOException("电子书章节数超过 " + chapterLimit + " 上限");
        title = boundedTitle(title);
        int start = 0, part = 1;
        boolean split = content.length() > MAX_CHAPTER_CHARS;
        while (start < content.length()) {
            int end = Math.min(start + MAX_CHAPTER_CHARS, content.length());
            if (end < content.length()) {
                int minimum = start + MAX_CHAPTER_CHARS / 2;
                int paragraph = -1, newline = -1, space = -1;
                // Search only this chunk, not the entire prefix (avoids quadratic work on long lines).
                for (int i = end - 1; i >= minimum; i--) {
                    char c = content.charAt(i);
                    if (c == '\n') {
                        if (newline < 0) newline = i;
                        if (i > minimum && content.charAt(i - 1) == '\n') { paragraph = i; break; }
                    } else if (c == ' ' && space < 0) space = i;
                }
                if (paragraph >= 0) end = paragraph + 1;
                else if (newline >= 0) end = newline + 1;
                else if (space >= 0) end = space + 1;
                if (end > start && Character.isHighSurrogate(content.charAt(end - 1))) end--;
            }
            String chunk = trimWhitespace(content.substring(start, end));
            if (!chunk.isEmpty()) {
                if (result.size() >= chapterBudget)
                    throw new IOException("电子书章节数超过 " + chapterLimit + " 上限");
                result.add(new Chapter(split ? title + "（" + part + "）" : title, chunk, spineIndex));
                part++;
            }
            start = end;
        }
    }

    private static void appendTextChapters(List<Chapter> chapters, String title, String source, int base) throws IOException {
        int first = chapters.size();
        appendChapters(chapters, title, source);
        int cursor = 0;
        for (int i = first; i < chapters.size(); i++) {
            Chapter chunk = chapters.get(i);
            int position = source.indexOf(chunk.text, cursor);
            if (position < 0) throw new IOException("无法定位文本章节");
            chapters.set(i, new Chapter(chunk.title, chunk.text, -1, base + position));
            cursor = position + chunk.text.length();
        }
    }

    static String boundedTitle(String title) {
        title = trimWhitespace(title).replaceAll("\\s+", " ");
        if (title.length() <= 200) return title;
        int end = Character.isHighSurrogate(title.charAt(199)) ? 199 : 200;
        return title.substring(0, end) + "…";
    }

    private static String normalizeLines(String value) {
        return value.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String trimWhitespace(String value) {
        int start = 0, end = value.length();
        while (start < end && isWhitespace(value.charAt(start))) start++;
        while (end > start && isWhitespace(value.charAt(end - 1))) end--;
        return value.substring(start, end);
    }

    private static boolean isWhitespace(char c) {
        return Character.isWhitespace(c) || c == '\u00a0' || c == '\ufeff';
    }

    private static String fileTitle(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        String title = dot > 0 ? name.substring(0, dot) : name;
        return title.isEmpty() ? "未命名电子书" : title;
    }

    private static byte[] readLimited(InputStream in, long limit, String message, Runnable check) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        long total = 0;
        while (true) {
            checkpoint(check);
            int n = in.read(buffer);
            if (n == -1) break;
            total += n;
            if (total > limit) throw new IOException(message);
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static String decode(byte[] bytes, int offset, Charset charset) throws CharacterCodingException {
        return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset)).toString();
    }

    private static boolean hasPrefix(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) if ((bytes[i] & 255) != prefix[i]) return false;
        return true;
    }

    private static Map<String, String> htmlEntities() {
        Map<String, String> result = new HashMap<String, String>();
        String[] names = {"nbsp", "ensp", "emsp", "thinsp", "ndash", "mdash", "lsquo", "rsquo", "ldquo", "rdquo",
                "hellip", "middot", "bull", "copy", "reg", "trade", "times", "divide", "laquo", "raquo", "euro", "pound", "yen", "cent",
                "amp", "lt", "gt", "quot", "apos", "sbquo", "bdquo", "deg", "plusmn", "sup1", "sup2", "sup3",
                "frac14", "frac12", "frac34", "iexcl", "iquest", "ordm", "ordf", "para", "sect", "dagger", "Dagger"};
        int[] codes = {160, 8194, 8195, 8201, 8211, 8212, 8216, 8217, 8220, 8221, 8230, 183, 8226, 169, 174, 8482,
                215, 247, 171, 187, 8364, 163, 165, 162,
                38, 60, 62, 34, 39, 8218, 8222, 176, 177, 185, 178, 179, 188, 189, 190, 161, 191, 186, 170, 182, 167, 8224, 8225};
        for (int i = 0; i < names.length; i++) result.put(names[i], "&#" + codes[i] + ";");
        return Collections.unmodifiableMap(result);
    }
}
