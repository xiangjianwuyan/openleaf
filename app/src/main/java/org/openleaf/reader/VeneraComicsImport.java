/**
 * 文件名：VeneraComicsImport.java
 * 所属模块：Android / 漫画归档导入
 * 文件职责：只读识别 VeneraX 离线包和 Next 合集，逐本生成私有暂存 CBZ。
 */
package org.openleaf.reader;

import org.json.JSONArray;
import org.json.JSONObject;
import org.openleaf.reader.core.ComicFlow;
import org.openleaf.reader.core.ComicInfo;
import org.openleaf.reader.core.ComicZipNames;
import org.openleaf.reader.core.VeneraComicsFormat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.CRC32;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** 外层结构错误在写库前拒绝；每本的元数据、图片和子归档错误留给该本处理。 */
final class VeneraComicsImport {
    enum Mode { VENERA_X, CBZ_COLLECTION, IMAGE_FOLDERS }

    static final class Entry {
        final String title, path;
        final boolean hasImages;
        final List<String> images = new ArrayList<>();
        /** 仅在核对单本清单后设置；不缓存图片字节，避免多本合集常驻大量封面。 */
        private String customCover;
        /** 原始添加时间只在新建书库行时生效，不写进 CBZ，以免改变内容指纹。0 表示缺失。 */
        long createdAt;
        private ComicFolderArchive<String> folder;

        Entry(String title, String path, boolean hasImages) {
            this.title = title;
            this.path = path;
            this.hasImages = hasImages;
        }
    }

    final List<Entry> comics = new ArrayList<>();
    private final ZipFile zip;
    // 合集中每本 CBZ 另建独立索引，子册的别名不能覆盖外层清单或其他册的实际取件路径。
    private final VeneraComicsFormat.ArchivePaths outerPaths = new VeneraComicsFormat.ArchivePaths();
    private final Runnable check;
    private final Mode mode;
    private final VeneraComicsFormat.Budget budget = new VeneraComicsFormat.Budget();
    private long remainingCoverBytes = VeneraComicsFormat.MAX_ARCHIVE_BYTES;
    private final byte[] buffer = new byte[64 * 1024];

    /** 调用者负责关闭 zip。普通图片 ZIP 返回空列表，交还原有单本引用流程。 */
    VeneraComicsImport(ZipFile zip, boolean manifestPackage, Runnable check) throws IOException {
        this(zip, manifestPackage ? Mode.VENERA_X : Mode.CBZ_COLLECTION, check);
    }

    VeneraComicsImport(ZipFile zip, Mode mode, Runnable check) throws IOException {
        this(zip, mode, check, null);
    }

    /** 在同一次打开的归档上确定书根，确认前不解压图片、不生成单册副本。 */
    VeneraComicsImport(ZipFile zip, Mode mode, Runnable check,
                       VeneraComicsFormat.ImageFolderChoice choice) throws IOException {
        this.zip = zip;
        this.check = check;
        this.mode = mode;
        List<String> files = index(zip, false);
        if (mode == Mode.IMAGE_FOLDERS) {
            indexFolders(files, choice);
            return;
        }
        if (mode == Mode.CBZ_COLLECTION) {
            for (String path : VeneraComicsFormat.collectionMembers(files)) {
                comics.add(new Entry(path.substring(path.lastIndexOf('/') + 1), path, true));
            }
            return;
        }
        JSONObject manifest = readObject("manifest.json", readMetadata("manifest.json"));
        long version = requiredLong(manifest, "version");
        if (version != VeneraComicsFormat.MANIFEST_VERSION)
            throw new IOException("不支持的 Venera 漫画包版本：" + version);
        requiredLong(manifest, "exportedAt");
        JSONArray list = manifest.optJSONArray("comics");
        if (list == null || list.length() < 1 || list.length() > VeneraComicsFormat.MAX_COMICS)
            throw new IOException("Venera 漫画包清单为空或数量超限");
        Map<String, Entry> byRoot = new HashMap<>();
        for (int i = 0; i < list.length(); i++) {
            check.run();
            JSONObject row = list.optJSONObject(i);
            if (row == null) throw new IOException("Venera 漫画清单项目不是对象");
            String root = comicRoot(row);
            Entry comic = new Entry(requiredString(row, "title"), root, requiredBoolean(row, "hasImages"));
            if (byRoot.put(root, comic) != null) throw new IOException("Venera 漫画清单包含重复作品");
            comics.add(comic);
        }
        // 按完整目录键建索引；含下划线的 ID 无需反向拆分，也不必每本重扫全部条目。
        for (String name : files) {
            if (!name.startsWith("comics/") || !ComicFlow.isImage(name)) continue;
            int slash = name.indexOf('/', 7);
            if (slash < 0) continue;
            Entry comic = byRoot.get(name.substring(0, slash));
            String relative = name.substring(slash + 1);
            if (comic != null && !VeneraComicsFormat.hidden(relative)) comic.images.add(relative);
        }
    }

    /** 用完整书根关联书目，章节内或外层目录的同名文件不能覆盖这本书。 */
    private void indexFolders(List<String> files, VeneraComicsFormat.ImageFolderChoice choice) throws IOException {
        Map<String, Entry> byRoot = new HashMap<>();
        for (Map.Entry<String, List<String>> group : VeneraComicsFormat.imageFolders(files, choice).entrySet()) {
            check.run();
            String root = group.getKey();
            Entry book = new Entry(root.substring(root.lastIndexOf('/') + 1), root, true);
            book.images.addAll(group.getValue());
            book.folder = new ComicFolderArchive<>();
            comics.add(book);
            byRoot.put(root, book);
        }
        for (String path : files) {
            check.run();
            int slash = path.lastIndexOf('/');
            if (slash < 0) continue;
            Entry book = byRoot.get(path.substring(0, slash));
            if (book != null) book.folder.sidecar(path.substring(slash + 1), path);
        }
    }

    private static String comicRoot(JSONObject row) throws IOException {
        String id = requiredString(row, "id");
        if (!VeneraComicsFormat.safeComponent(id)) throw new IOException("Venera 漫画 ID 无效");
        return "comics/" + VeneraComicsFormat.comicDirectory(id, requiredLong(row, "comicType"));
    }

    /** 所有条目都扣预算，包括隐藏文件和目录。归档名只作索引，不用作磁盘目标路径。 */
    private List<String> index(ZipFile source, boolean nested) throws IOException {
        if (nested && source.size() > ComicFlow.MAX_ENTRIES) throw new IOException("子漫画条目数超过上限");
        VeneraComicsFormat.ArchivePaths paths = nested ? new VeneraComicsFormat.ArchivePaths() : outerPaths;
        List<String> files = new ArrayList<>();
        Enumeration<? extends ZipEntry> entries = source.entries();
        while (entries.hasMoreElements()) {
            check.run();
            ZipEntry entry = entries.nextElement();
            budget.reserve(entry.getSize());
            String name = paths.addZipEntry(entry.getName());
            if (name != null) files.add(name);
        }
        paths.verifyParents(check);
        return files;
    }

    /** 完整关闭后才转移暂存文件所有权，取消或损坏时删除本次半成品。 */
    File extractComic(File cache, Entry comic) throws IOException {
        check.run();
        if (!comic.hasImages) throw new IOException("没有离线图片");
        File output = File.createTempFile("openleaf-venera-", ".cbz", cache);
        boolean complete = false;
        try {
            if (mode == Mode.IMAGE_FOLDERS) {
                // 不解压到来源命名的目录。逐页核对外层 CRC，重打包不能掩盖原页损坏。
                comic.folder.write(output, comic.images, this::copy,
                        (name, out, limit) -> copy(comic.path + "/" + name, out, limit));
            } else if (mode == Mode.VENERA_X) {
                writeComic(output, comic);
            } else {
                // 保留原 CBZ 字节和书库哈希，不递归打开下一层合集。
                try (OutputStream out = new FileOutputStream(output)) {
                    copy(comic.path, out, VeneraComicsFormat.MAX_ARCHIVE_BYTES);
                }
                try (ZipFile child = ComicZipNames.open(output, cache, check)) {
                    index(child, true);
                }
            }
            check.run();
            complete = true;
            return output;
        } finally {
            if (!complete) output.delete();
        }
    }

    private void writeComic(File output, Entry comic) throws IOException {
        String metaPath = comic.path + "/meta.json";
        byte[] data = readMetadata(metaPath);
        JSONObject meta = readObject(metaPath, data);
        if (!comic.path.equals(comicRoot(meta))) throw new IOException("漫画元数据与清单不匹配");
        Object created = meta.opt("createdAt");
        if (created instanceof Long || created instanceof Integer) {
            long millis = ((Number) created).longValue();
            if (millis > 0 && millis <= System.currentTimeMillis()) comic.createdAt = millis;
        }
        if (meta.opt("customCover") instanceof String && meta.opt("coverSourceKey") instanceof String) {
            comic.customCover = VeneraComicsFormat.customCoverPath(meta.optString("customCover"),
                    meta.optString("coverSourceKey"), requiredLong(meta, "comicType"));
        }
        List<String> images = comic.images;
        images.sort(VeneraComicsFormat::comparePaths);
        String declared = optionalImagePath(meta, "cover");
        String cover = declared != null && images.contains(declared) ? declared : null;
        // X 的 cover 可以直接引用正文。只有章节目录外的独立封面、以及约定的 cover.* 才不计页。
        boolean chapterPages = false;
        for (String image : images) {
            if (image.indexOf('/') >= 0 && !ComicFlow.isNamedCoverImage(image)) {
                chapterPages = true;
                break;
            }
        }
        List<String> pages = new ArrayList<>();
        for (String image : images) {
            if (ComicFlow.isNamedCoverImage(image)) {
                if (cover == null && image.indexOf('/') < 0) cover = image;
            } else if (!(chapterPages && image.indexOf('/') < 0 && image.equals(cover))) {
                pages.add(image);
            }
        }
        if (pages.isEmpty()) throw new IOException("没有可用正文图片");
        // 不重复写入共享图片，避免大图额外占用单本展开预算。折叠章节后用新页名定位封面。
        String shared = pages.contains(cover) ? cover : null;
        if (shared != null) cover = null;
        if (pages.size() + 2 + (cover == null ? 0 : 1) > ComicFlow.MAX_ENTRIES)
            throw new IOException("单本漫画条目数超过上限");
        String title = optionalString(meta, "title", comic.title);
        String author = optionalString(meta, "subtitle", "");
        String description = optionalString(meta, "description", "");
        List<String> flattened = new ArrayList<>();
        // JSON 和 XML 使用同一组已校验的标签与章表，避免再解析生成的文件或写入未下载章节。
        List<String> labels = VeneraComicMetadata.tags(meta);
        String prefix = VeneraComicMetadata.bookFields(title, author, labels).toString();
        StringBuilder notes = new StringBuilder();
        byte[] metadata = chapterMetadata(meta, data, prefix, pages, flattened, shared, notes);
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(output))) {
            putBytes(out, "metadata.json", metadata);
            putBytes(out, "ComicInfo.xml", comicInfoXml(title, author, description, labels, pages.size(),
                    flattened.isEmpty() ? "" : notes.toString()));
            if (cover != null) putImage(out, comic.path + "/" + cover, "cover" + extensionOf(cover));
            if (flattened.isEmpty()) {
                for (String page : pages) putImage(out, comic.path + "/" + page, page);
            } else {
                for (int i = 0; i < flattened.size(); i++) {
                    String page = flattened.get(i);
                    putImage(out, comic.path + "/" + page, (i + 1) + extensionOf(page));
                }
            }
        }
    }

    /** 把可完整还原的 X 离线章节转换成 Next 的扁平页码。验证结束前不改变原目录或页序。 */
    private static byte[] chapterMetadata(JSONObject meta, byte[] data, String prefix,
                                          List<String> pages, List<String> flattened, String shared,
                                          StringBuilder notes) {
        String sharedField = shared == null ? "" : ",\"cover\":" + JSONObject.quote(shared);
        byte[] fallback = (prefix + sharedField + "}").getBytes(StandardCharsets.UTF_8);
        JSONArray ids = meta.optJSONArray("downloadedChapters");
        if (ids == null || ids.length() < 2 || meta.optJSONObject("chapters") == null) return fallback;
        Set<String> downloaded = new HashSet<>();
        for (int i = 0; i < ids.length(); i++) {
            if (!(ids.opt(i) instanceof String)) return fallback;
            downloaded.add((String) ids.opt(i));
        }
        Map<String, String> titles = VeneraComicMetadata.chapterTitles(data);
        Map<String, List<String>> ordered = VeneraComicsFormat.offlineChapters(pages, titles.keySet(), downloaded);
        if (ordered.isEmpty()) return fallback;
        StringBuilder json = new StringBuilder(prefix).append(",\"chapters\":[");
        int start = 1;
        for (Map.Entry<String, List<String>> entry : ordered.entrySet()) {
            String label = titles.get(entry.getKey()).trim();
            if (label.isEmpty() || label.length() > 512) return fallback;
            int end = start + entry.getValue().size() - 1;
            VeneraComicMetadata.appendRange(json, label, start, end);
            if (notes.length() > 0) notes.append("; ");
            notes.append(label).append(": ").append(start).append('-').append(end);
            start = end + 1;
        }
        for (List<String> chapter : ordered.values()) flattened.addAll(chapter);
        json.append(']');
        if (shared != null) json.append(",\"cover\":").append(JSONObject.quote(
                (flattened.indexOf(shared) + 1) + extensionOf(shared)));
        byte[] result = json.append('}').toString().getBytes(StandardCharsets.UTF_8);
        if (result.length > VeneraComicsFormat.MAX_METADATA_BYTES) {
            flattened.clear();
            return fallback;
        }
        return result;
    }

    private void putImage(ZipOutputStream out, String source, String target) throws IOException {
        ZipEntry entry = new ZipEntry(target);
        entry.setTime(0L);
        out.putNextEntry(entry);
        copy(source, out, ComicFlow.MAX_ENTRY_BYTES);
        out.closeEntry();
    }

    /** 重新压缩会生成新的 CRC，必须在此之前检查源数据，否则损坏的图片会被误认为完好。 */
    private long copy(String path, OutputStream out, long limit) throws IOException {
        ZipEntry entry = zip.getEntry(outerPaths.originalName(path));
        if (entry == null || entry.isDirectory()) throw new IOException("漫画包缺少：" + path);
        long size = entry.getSize();
        if (size < 0 || size > limit) throw new IOException("漫画包条目大小超过上限：" + path);
        CRC32 crc = new CRC32();
        long total = 0;
        try (InputStream input = zip.getInputStream(entry)) {
            int count;
            while ((count = input.read(buffer)) != -1) {
                check.run();
                if (count > size - total) throw new IOException("条目实际大小超过声明：" + path);
                out.write(buffer, 0, count);
                crc.update(buffer, 0, count);
                total += count;
            }
        }
        if (total != size || crc.getValue() != entry.getCrc()) throw new IOException("条目校验失败：" + path);
        return total;
    }

    /** 仅新书在外层 ZIP 关闭前读取。重复引用同一文件也累计实际读取预算，坏图回退，取消照常上抛。 */
    byte[] readCustomCover(Entry comic, int maxBytes) {
        if (comic.customCover == null) return null;
        ZipEntry entry = zip.getEntry(outerPaths.originalName(comic.customCover));
        if (entry == null || entry.isDirectory() || entry.getSize() <= 0
                || entry.getSize() > Math.min(maxBytes, remainingCoverBytes)) return null;
        remainingCoverBytes -= entry.getSize();
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream((int) entry.getSize());
            copy(comic.customCover, bytes, maxBytes);
            return bytes.toByteArray();
        } catch (IOException damaged) {
            // 可选图片的解压或 CRC 校验失败不能阻止已通过验证的正文入库。
            return null;
        }
    }

    private byte[] readMetadata(String name) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        copy(name, bytes, VeneraComicsFormat.MAX_METADATA_BYTES);
        return bytes.toByteArray();
    }

    private static JSONObject readObject(String name, byte[] data) throws IOException {
        try {
            return VeneraComicMetadata.parse(data);
        } catch (IOException malformed) {
            throw new IOException("Venera JSON 格式错误：" + name, malformed);
        }
    }

    private static String optionalImagePath(JSONObject object, String key) throws IOException {
        if (!object.has(key) || object.isNull(key)) return null;
        // X 的必检清单沿用条目本身的路径语义；非法引用仍按当前册失败。
        return VeneraComicsFormat.ArchivePaths.imageReference(requiredString(object, key));
    }

    private static String optionalString(JSONObject object, String key, String fallback) {
        Object value = object.opt(key);
        return value instanceof String && !((String) value).trim().isEmpty() ? ((String) value).trim() : fallback;
    }

    private static String requiredString(JSONObject object, String key) throws IOException {
        Object value = object.opt(key);
        if (!(value instanceof String) || ((String) value).isEmpty())
            throw new IOException("Venera 字段缺失或类型错误：" + key);
        return (String) value;
    }

    private static long requiredLong(JSONObject object, String key) throws IOException {
        Object value = object.opt(key);
        if (!(value instanceof Long || value instanceof Integer)) throw new IOException("Venera 字段缺失或类型错误：" + key);
        return ((Number) value).longValue();
    }

    private static boolean requiredBoolean(JSONObject object, String key) throws IOException {
        Object value = object.opt(key);
        if (!(value instanceof Boolean)) throw new IOException("Venera 字段缺失或类型错误：" + key);
        return (Boolean) value;
    }

    private static String extensionOf(String path) {
        int dot = path.lastIndexOf('.');
        return dot >= 0 ? path.substring(dot).toLowerCase(Locale.ROOT) : ".jpg";
    }

    /** 与 Venera Next 的 CBZ 导出保持同一字段含义；输出固定顺序以保证重复导入字节稳定。 */
    private static byte[] comicInfoXml(String title, String author, String description,
                                       List<String> labels, int pageCount, String notes) {
        ComicInfoTags tags = comicInfoTags(author, labels);
        String base = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<ComicInfo><Title>" + xml(title) + "</Title>"
                + "<Series>" + xml(title) + "</Series>"
                + (tags.writer.isEmpty() ? "" : "<Writer>" + xml(tags.writer) + "</Writer>")
                + (tags.genres.isEmpty() ? "" : "<Genre>" + xml(String.join(", ", tags.genres)) + "</Genre>")
                + (tags.tags.isEmpty() ? "" : "<Tags>" + xml(String.join(", ", tags.tags)) + "</Tags>")
                + "<PageCount>" + pageCount + "</PageCount>"
                + (description.isEmpty() ? "" : "<Summary>" + xml(description) + "</Summary>");
        // XML 的读取预算小于 JSON。长章表已有 JSON 原件，不能挤掉作者、简介等其他字段。
        if (!notes.isEmpty() && notes.length() <= ComicInfo.MAX_XML_BYTES) {
            byte[] full = (base + "<Notes>Chapters: " + xml(notes) + "</Notes></ComicInfo>")
                    .getBytes(StandardCharsets.UTF_8);
            if (full.length <= ComicInfo.MAX_XML_BYTES) return full;
        }
        return (base + "</ComicInfo>").getBytes(StandardCharsets.UTF_8);
    }

    private static ComicInfoTags comicInfoTags(String author, List<String> source) {
        LinkedHashSet<String> writers = new LinkedHashSet<>();
        LinkedHashSet<String> genres = new LinkedHashSet<>();
        LinkedHashSet<String> tags = new LinkedHashSet<>();
        if (!author.isEmpty()) writers.add(author);
        for (String raw : source) {
            String value = raw.trim();
            if (value.isEmpty()) continue;
            int separator = value.indexOf(':');
            if (separator <= 0) {
                tags.add(value);
                continue;
            }
            String key = value.substring(0, separator).trim().toLowerCase(Locale.ROOT);
            List<String> values = splitComicInfoValues(value.substring(separator + 1));
            if (values.isEmpty()) continue;
            switch (key) {
                case "author":
                case "authors":
                case "artist":
                case "artists":
                    writers.addAll(values);
                    break;
                case "category":
                case "categories":
                case "genre":
                case "genres":
                    genres.addAll(values);
                    break;
                case "tag":
                case "tags":
                    tags.addAll(values);
                    break;
                default:
                    tags.add(value);
                    break;
            }
        }
        return new ComicInfoTags(String.join(", ", writers), new ArrayList<>(genres), new ArrayList<>(tags));
    }

    private static List<String> splitComicInfoValues(String value) {
        List<String> result = new ArrayList<>();
        for (String item : value.split("[,，]")) {
            String trimmed = item.trim();
            if (!trimmed.isEmpty()) result.add(trimmed);
        }
        return result;
    }

    private static final class ComicInfoTags {
        final String writer;
        final List<String> genres;
        final List<String> tags;

        ComicInfoTags(String writer, List<String> genres, List<String> tags) {
            this.writer = writer;
            this.genres = genres;
            this.tags = tags;
        }
    }

    private static String xml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private static void putBytes(ZipOutputStream out, String name, byte[] bytes) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0L);
        out.putNextEntry(entry);
        out.write(bytes);
        out.closeEntry();
    }
}
