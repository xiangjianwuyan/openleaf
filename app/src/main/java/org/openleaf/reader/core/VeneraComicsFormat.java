/**
 * 文件名：VeneraComicsFormat.java
 * 所属模块：reader.core / Venera 文件导入
 * 文件职责：判别 VeneraX 离线包与 Next 的 CBZ 合集，统一路径和解压预算。
 */
package org.openleaf.reader.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** 普通图片 ZIP 与章节包不能被误拆为多个作品。 */
public final class VeneraComicsFormat {
    public static final String BUNDLE = "venera_comics";
    public static final String FOLDER = "comic_folder";
    public static final int MANIFEST_VERSION = 1;
    public static final int MAX_COMICS = 1000;
    public static final int MAX_ARCHIVE_ENTRIES = 100000;
    public static final long MAX_ARCHIVE_BYTES = ComicFlow.MAX_UNCOMPRESSED;
    public static final long MAX_METADATA_BYTES = 1024L * 1024;
    private static final String COVER_SCHEME = "collection://";
    private static final Pattern COVER_NAME = Pattern.compile("[A-Za-z0-9_-]+\\.(?:jpe?g|png|webp|gif|avif)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern RESERVED_NAME = Pattern.compile(
            "(con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\\..*)?", Pattern.CASE_INSENSITIVE);

    private VeneraComicsFormat() { }

    /** 仅按文件名判定，调用方仍必须校验 ZIP 内容。 */
    public static boolean isBundleName(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith("." + BUNDLE);
    }

    /** 目录扫描、筛选和重试使用同一组类型，普通 CBZ/ZIP 仍使用书库的 comic 格式。 */
    public static boolean isComicFormat(String format) {
        return BUNDLE.equals(format) || FOLDER.equals(format) || "comic".equals(format);
    }

    /** X 的自选封面只允许引用同一来源的包内文件。借用的 URL、无效文件名和来源冲突均回退原封面。 */
    public static String customCoverPath(String ref, String sourceKey, long comicType) {
        if (ref == null || !ref.startsWith(COVER_SCHEME) || ref.length() > COVER_SCHEME.length() + 200
                || sourceKey == null || sourceKey.isEmpty()) return null;
        String name = ref.substring(COVER_SCHEME.length());
        if (!COVER_NAME.matcher(name).matches()) return null;
        boolean matches;
        if ("local".equals(sourceKey)) matches = comicType == 0;
        else if (sourceKey.startsWith("Unknown:")) matches = sourceKey.equals("Unknown:" + comicType);
        else matches = sourceNumber(sourceKey) == comicType;
        return matches ? "collection_covers/" + name : null;
    }

    /** VeneraX 的插件类型取自 Dart VM 的字符串编号：逐 UTF-16 码元做 32 位运算，结果保留 30 位。 */
    private static int sourceNumber(String sourceKey) {
        int value = 0;
        for (int i = 0; i < sourceKey.length(); i++) {
            value = (value + sourceKey.charAt(i)) * 1025;
            value ^= value >>> 6;
        }
        value *= 9;
        value ^= value >>> 11;
        return Math.max(1, (value * 32769) & 0x3fffffff);
    }

    /**
     * 单本 CBZ 只允许剥去一层共同目录。逐项判定供流式阅读和随机访问共用：
     * 看到散文件或第二个目录后，后续条目不能再把某一章提升为整本。
     */
    public static final class BookRoot {
        private String prefix;

        /** 输入为原始文件条目名，不包括目录项；隐藏的系统附属文件不影响判断。 */
        public void accept(String name) {
            if ("".equals(prefix) || !safeArchiveEntry(name) || hidden(name)) return;
            int slash = name.indexOf('/');
            if (slash < 0) prefix = "";
            else if (prefix == null) prefix = name.substring(0, slash + 1);
            else if (!name.startsWith(prefix)) prefix = "";
        }

        /** 非空前缀带末尾斜杠，原路径始终保留用于查找 ZIP 条目。 */
        public String prefix() { return prefix == null ? "" : prefix; }
    }

    /** 只有共同目录中带 Venera 标记才采用内层书目；普通章节中的 XML 不能覆盖整本。 */
    public static String metadataRoot(List<String> files) {
        BookRoot root = new BookRoot();
        for (String name : files) root.accept(name);
        String prefix = root.prefix();
        if (!prefix.isEmpty()) {
            for (String name : files) {
                if (name.startsWith(prefix) && "metadata.json".equalsIgnoreCase(name.substring(prefix.length())))
                    return prefix;
            }
        }
        return "";
    }

    /** 输入已通过路径检查的文件名。只认根目录或一个共同外目录，没有明确证据就按单本处理。 */
    public static List<String> collectionMembers(Iterable<String> files) throws IOException {
        String parent = null;
        List<String> result = new ArrayList<>();
        Set<String> names = new java.util.HashSet<>();
        for (String name : files) {
            if (hidden(name)) continue;
            int slash = name.lastIndexOf('/');
            if (!name.toLowerCase(Locale.ROOT).endsWith(".cbz") || slash != name.indexOf('/'))
                return Collections.emptyList();
            if (!names.add(name.toLowerCase(Locale.ROOT)))
                throw new IOException("漫画合集包含大小写冲突的文件名：" + name);
            String prefix = name.substring(0, slash + 1);
            if (parent != null && !parent.equals(prefix)) return Collections.emptyList();
            parent = prefix;
            result.add(name);
        }
        if (result.size() > MAX_COMICS) throw new IOException("漫画合集超过 1000 本上限");
        // 自然序把 01 和 1 视作相同，补上原名次序以消除提供器枚举顺序的影响。
        result.sort(VeneraComicsFormat::comparePaths);
        return result;
    }

    /** 在所有条目通过校验后才询问；返回 true 以外层为书根，false 按子目录分册。 */
    public interface ImageFolderChoice {
        boolean combine(String outer, List<String> folders);
    }

    /** 不需要交互的调用者仍按原有分册规则读取。 */
    public static Map<String, List<String>> imageFolders(List<String> files) throws IOException {
        return imageFolders(files, null);
    }

    /**
     * 仅用于用户明确选择按目录分册的 ZIP。键为书根（不含末尾斜杠），值是相对书根的图片名。
     * 只剥去一层不含图片的共同外目录；封面也是图片，不能把带封面的整本拆成零散章节。
     * 所有可见图片都必须有归属，不能在成功回执里悄悄遗漏根目录散页或嵌套归档。
     */
    public static Map<String, List<String>> imageFolders(List<String> files, ImageFolderChoice choice) throws IOException {
        String outer = null;
        boolean unwrap = true;
        List<String> images = new ArrayList<>();
        for (String name : files) {
            if (!safeArchiveEntry(name)) throw new IOException("漫画合集包含不安全路径");
            if (hidden(name)) continue;
            String archiveKind = AutoRead.archiveKind(name);
            if ("zip".equals(archiveKind) || "rar".equals(archiveKind)
                    || "7z".equals(archiveKind) || "tar".equals(archiveKind))
                throw new IOException("图片合集内不能再放压缩包，请用普通文件导入选择归档文件");
            if (!ComicFlow.isImage(name)) continue;
            int slash = name.indexOf('/');
            if (slash < 0) throw new IOException("合集根目录有图片，请用普通文件导入整本，或先按书整理图片");
            if (outer == null) outer = name.substring(0, slash + 1);
            if (!name.startsWith(outer) || name.lastIndexOf('/') == slash) unwrap = false;
            images.add(name);
        }
        if (images.isEmpty()) throw new IOException("ZIP 中没有含图片的漫画文件夹");
        Map<String, List<String>> books = new TreeMap<>(VeneraComicsFormat::comparePaths);
        boolean flat = true;
        for (String name : images) {
            int slash = name.indexOf('/', unwrap ? outer.length() : 0);
            if (name.lastIndexOf('/') != slash) flat = false;
            String root = name.substring(0, slash);
            books.computeIfAbsent(root, key -> new ArrayList<>()).add(name.substring(slash + 1));
            if (books.size() > MAX_COMICS) throw new IOException("漫画合集超过 1000 本上限");
        }
        // “作品/章/页”和“合集/书/页”结构相同。若已有更深的章节，或整本连同清单必然超限，
        // 继续按书导入；只在两种解释都可用时展示目录，不根据“第几章”等语言特征猜测。
        if (choice == null || !unwrap || !flat) return books;
        // 与 ComicFolderArchive.write 一致：固定生成 JSON，另为可能保留的书根 XML 预留一项。
        if (images.size() >= ComicFlow.MAX_ENTRIES || (images.size() == ComicFlow.MAX_ENTRIES - 1
                && files.stream().anyMatch((outer + "ComicInfo.xml")::equalsIgnoreCase))) return books;
        List<String> titles = new ArrayList<>();
        Map<String, List<String>> readable = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> book : books.entrySet()) {
            if (book.getValue().stream().allMatch(ComicFlow::isNamedCoverImage)) continue;
            titles.add(book.getKey().substring(outer.length()));
            readable.put(book.getKey(), book.getValue());
        }
        // 全包只有封面时沿用原有的缺页提示；有正文时预览和实际拆出的书必须一一对应。
        if (titles.isEmpty()) return books;
        String title = outer.substring(0, outer.length() - 1);
        if (!choice.combine(title, Collections.unmodifiableList(titles))) return readable;
        List<String> pages = new ArrayList<>(images.size());
        for (String image : images) pages.add(image.substring(outer.length()));
        return Collections.singletonMap(title, pages);
    }

    /** 系统附属文件不参与识别，但仍须先做安全和容量检查。 */
    public static boolean hidden(String name) {
        for (String part : name.split("/"))
            if (part.startsWith(".") || "__MACOSX".equals(part)) return true;
        return false;
    }

    public static int comparePaths(String a, String b) {
        int result = ComicFlow.naturalCompare(a, b);
        return result != 0 ? result : a.compareTo(b);
    }

    /**
     * 按 X 目录清单的原顺序关联已下载章节。图片已排好自然序、去掉独立封面。
     * 只在每个实际目录恰好对应一个章节时返回映射；混有散页、层级过深或 ID 冲突时保留原目录。
     */
    public static Map<String, List<String>> offlineChapters(List<String> pages, Iterable<String> chapterIds,
                                                             Set<String> downloaded) {
        Map<String, List<String>> byDirectory = new HashMap<>();
        for (String page : pages) {
            int slash = page.indexOf('/');
            if (slash <= 0 || slash != page.lastIndexOf('/')) return Collections.emptyMap();
            byDirectory.computeIfAbsent(page.substring(0, slash), k -> new ArrayList<>()).add(page);
            if (byDirectory.size() > ComicChapters.MAX_CHAPTERS) return Collections.emptyMap();
        }
        if (byDirectory.size() < 2) return Collections.emptyMap();
        Map<String, List<String>> ordered = new LinkedHashMap<>();
        for (String id : chapterIds) {
            if (!downloaded.contains(id)) continue;
            // 对齐 LocalManager.getChapterDirectoryName；只拿结果匹配归档键，不拼接磁盘路径。
            StringBuilder directory = new StringBuilder();
            for (int i = 0; i < id.length(); i++) {
                char c = id.charAt(i);
                directory.append("/\\:*?\"<>|".indexOf(c) >= 0 ? '_' : c);
            }
            List<String> images = byDirectory.remove(directory.toString());
            if (images == null) return Collections.emptyMap();
            ordered.put(id, images);
        }
        return byDirectory.isEmpty() ? ordered : Collections.emptyMap();
    }

    /** 每个来源共用预算，外层和每个内层条目都扣减；失败子包已消耗的预算不回退。 */
    public static final class Budget {
        private int entries;
        private long bytes;

        public void reserve(long size) throws IOException {
            if (++entries > MAX_ARCHIVE_ENTRIES) throw new IOException("漫画包条目数超过上限");
            if (size < 0 || size > MAX_ARCHIVE_BYTES - bytes)
                throw new IOException("漫画包累计展开大小超过上限");
            bytes += size;
        }
    }

    /** 同一归档中的路径必须能组成一棵目录树。只存显式条目，避免为每个深层文件常驻多份父路径。 */
    public static final class ArchivePaths {
        private final Map<String, Boolean> directories = new HashMap<>();
        private final Map<String, String> originalNames = new HashMap<>();

        /**
         * 仅对 ZIP 条目兼容 Windows 分隔符和当前目录，返回文件的逻辑相对路径，目录返回 null。
         * 先拒绝绝对路径，再去掉空段和单点段；不消解 ..，必须交给原有路径规则拒绝。
         * 文件系统与文档提供器的单个显示名不经过这里，不能用分隔符伪造子目录。
         */
        public String addZipEntry(String raw) throws IOException {
            String name = checkedName(raw);
            if (name == null) return null;
            boolean directory = isDirectory(raw);
            if (directories.putIfAbsent(name.toLowerCase(Locale.ROOT), directory) != null)
                throw new IOException("漫画包包含重复或大小写冲突条目：" + name);
            if (directory) return null;
            if (!name.equals(raw)) originalNames.put(name, raw);
            return name;
        }

        /** Unicode Path 只能替换名字，不能改变文件类型，也不能借安全别名掩盖旧名中的越界段。 */
        static void validateReplacement(String raw, String replacement) throws IOException {
            if (isDirectory(raw) != isDirectory(replacement)
                    || checkedName(raw) == null || checkedName(replacement) == null)
                throw new IOException("漫画 ZIP 文件名与扩展路径不一致");
        }

        private static boolean isDirectory(String name) {
            return name.endsWith("/") || name.endsWith("\\");
        }

        /** 清单中的路径相对书根。先单独校验再拼接书根，避免绝对路径被误当作重复分隔符。 */
        public static String imageReference(String raw) throws IOException {
            String name = checkedName(raw);
            if (name == null || isDirectory(raw) || !ComicFlow.isImage(name))
                throw new IOException("Venera 封面路径无效：" + raw);
            return name;
        }

        private static String checkedName(String raw) throws IOException {
            String path = raw.replace('\\', '/');
            if (path.isEmpty() || path.startsWith("/") || path.endsWith("/."))
                throw new IOException("漫画包包含不安全路径：" + raw);
            boolean directory = path.endsWith("/");
            String name = directory ? path.substring(0, path.length() - 1) : path;
            if (path.startsWith("./") || path.contains("/./") || path.contains("//")) {
                StringBuilder cleaned = new StringBuilder();
                for (String part : path.split("/")) {
                    if (part.isEmpty() || ".".equals(part)) continue;
                    if (cleaned.length() > 0) cleaned.append('/');
                    cleaned.append(part);
                }
                name = cleaned.toString();
                if (directory && name.isEmpty()) return null; // 归档工具写出的 ./ 根目录项，仍计入容量预算。
            }
            if (!safeArchiveEntry(name)) throw new IOException("漫画包包含不安全路径：" + name);
            return name;
        }

        /** 只在读取 ZIP 内容时还原条目名，避免改变原件或用逻辑名查找不存在的文件。 */
        public String originalName(String name) { return originalNames.getOrDefault(name, name); }

        /** 父文件可能排在子项之后，须等索引完整再检查；显式空目录和隐藏文件也不能例外。 */
        public void verifyParents(Runnable check) throws IOException {
            for (String path : directories.keySet()) {
                check.run();
                for (int slash = path.lastIndexOf('/'); slash > 0; slash = path.lastIndexOf('/', slash - 1)) {
                    String parent = path.substring(0, slash);
                    if (Boolean.FALSE.equals(directories.get(parent)))
                        throw new IOException("漫画包文件与目录冲突：" + parent);
                }
            }
        }
    }

    /**
     * 将归档条目限制为相对 POSIX 路径。拒绝盘符、绝对路径、反斜杠、NUL 和越界段，
     * 避免 ZIP Slip 及不同平台对同一条目的解释不一致。
     */
    public static boolean safeArchiveEntry(String name) {
        if (name == null || name.isEmpty() || name.indexOf('\0') >= 0
                || name.indexOf('\\') >= 0 || name.startsWith("/")
                || name.indexOf(':') >= 0) return false;
        String[] parts = name.split("/", -1);
        if (parts.length > 32) return false;
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part)) return false;
            if (!safePart(part)) return false;
        }
        return true;
    }

    /** manifest 中的漫画目录名，要求 id/type 组合稳定且不可携带路径。 */
    public static String comicDirectory(String id, long comicType) {
        if (!safeComponent(id))
            throw new IllegalArgumentException("Venera 漫画 ID 无效");
        return id + "_" + comicType;
    }

    public static boolean safeComponent(String value) {
        return value != null && !value.isEmpty() && safePart(value)
                && value.indexOf('/') < 0 && value.indexOf('\\') < 0
                && !".".equals(value) && !"..".equals(value);
    }

    /** VeneraNext 的归档提取边界：保持 ZIP 在 Windows/Android 提供器间可移植。 */
    private static boolean safePart(String part) {
        if (part.isEmpty() || part.endsWith(".") || part.endsWith(" ")) return false;
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (c == '\0' || c == '<' || c == '>' || c == ':' || c == '"'
                    || c == '|' || c == '?' || c == '*') return false;
        }
        return !RESERVED_NAME.matcher(part).matches();
    }
}
