/**
 * 文件名：EpubComic.java
 * 所属模块：reader.core / 本地漫画导入
 * 文件职责：在同一份 EPUB 上按书脊和文档内顺序索引图片，提供有界的逐页复制和目录信息。
 */
package org.openleaf.reader.core;

import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;

/** 只在用户指定以漫画方式导入时打开。所有源路径都是 ZIP 内部键，输出统一按阅读序号命名。 */
public final class EpubComic implements AutoCloseable {
    public final String title, author;
    /** 键为从 1 开始的章首页，少于两个有效目录目标时整本平铺。 */
    public final Map<Integer, String> chapters;
    /** 按序列出的目标文件名，末尾可含一张不占正文页的独立封面。 */
    public final List<String> images;
    public final int pageCount;
    /** 封面同时是正文时指向首次出现的页，避免删页或写双份。 */
    public final String sharedCover;
    private final BookParser.Archive archive;
    private final Map<String, String> sources = new LinkedHashMap<>();
    private final Map<String, String> types = new HashMap<>();
    private final byte[] buffer = new byte[64 * 1024];

    /** 返回的对象持有原文件，调用方须在结束或取消时关闭它。 */
    public static EpubComic open(File file, Runnable check) throws IOException {
        if (file.length() > BookParser.MAX_IMPORT_BYTES) throw new IOException("EPUB 文件大小超过上限");
        BookParser.Archive archive = new BookParser.Archive(file, check);
        try {
            return new EpubComic(archive);
        } catch (IOException | RuntimeException | Error failure) {
            try { archive.close(); } catch (IOException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }

    private EpubComic(BookParser.Archive archive) throws IOException {
        this.archive = archive;
        BookParser.PackageHandler opf = BookParser.comicPackage(archive);
        title = BookParser.boundedTitle(opf.title.toString());
        author = opf.authors.toString();
        BookParser.Item cover = opf.manifest.get(opf.coverMetaId);
        for (BookParser.Item item : opf.manifest.values()) {
            String path = BookParser.resolvePath(opf.comicBase, item.href);
            types.putIfAbsent(path, item.mediaType);
            if (cover == null && BookParser.hasToken(item.properties, "cover-image")) cover = item;
        }
        Map<String, String> labels = BookParser.tocLabels(archive, opf, opf.comicBase);
        Map<Integer, String> starts = new LinkedHashMap<>();
        for (String id : opf.spine) {
            check();
            BookParser.Item item = opf.manifest.get(id);
            if (item == null) throw new IOException("EPUB spine 引用了缺失的条目：" + id);
            String path = BookParser.resolvePath(opf.comicBase, item.href);
            List<String> pages = pages(path, item.mediaType);
            if (pages.isEmpty()) continue;
            if (labels.containsKey(path)) starts.put(sources.size() + 1, labels.get(path));
            for (String page : pages) {
                if (sources.size() >= ComicFlow.MAX_ENTRIES - 1) throw new IOException("漫画页数超过上限");
                sources.put((sources.size() + 1) + extension(page), page);
            }
        }
        pageCount = sources.size();
        if (pageCount == 0) throw new IOException("EPUB 没有可导入的图片页");
        if (starts.size() < 2) starts.clear();
        else if (!starts.containsKey(1)) {
            Map<Integer, String> prefixed = new LinkedHashMap<>();
            prefixed.put(1, title.isEmpty() ? "序页" : title);
            prefixed.putAll(starts);
            starts = prefixed;
        }
        if (starts.size() > ComicChapters.MAX_CHAPTERS) starts.clear();
        chapters = Collections.unmodifiableMap(starts);
        sharedCover = addCover(cover, opf.comicBase);
        images = Collections.unmodifiableList(new ArrayList<>(sources.keySet()));
    }

    private void check() {
        if (archive.check != null) archive.check.run();
    }

    /** OPF 可指定独立图片、正文中的图片或包含图片的封面文档；失效引用不阻断正文。 */
    private String addCover(BookParser.Item item, String base) {
        if (item == null) return null;
        try {
            List<String> pages = pages(BookParser.resolvePath(base, item.href), item.mediaType);
            if (pages.isEmpty()) return null;
            String path = pages.get(0);
            for (Map.Entry<String, String> page : sources.entrySet())
                if (page.getValue().equals(path)) return page.getKey();
            if (pageCount + 2 <= ComicFlow.MAX_ENTRIES && archive.sizes.get(path) <= BookParser.MAX_COVER_BYTES)
                sources.put("cover" + extension(path), path);
        } catch (IOException missing) {
            // 可选封面丢失时由现有 CBZ 导入器选择首张可读正文。取消异常仍上抛。
        }
        return null;
    }

    private String extension(String path) throws IOException {
        Long size = archive.sizes.get(path);
        if (size == null || size == 0 || archive.entries.get(path).isDirectory())
            throw new IOException("EPUB 缺少图片：" + path);
        if (size > ComicFlow.MAX_ENTRY_BYTES) throw new IOException("漫画单张图片大小超过上限");
        if (ComicFlow.isImage(path)) return path.substring(path.lastIndexOf('.')).toLowerCase(Locale.ROOT);
        // 少数导出器只在 OPF 声明图片类型，资源名本身没有扩展名。
        String type = types.get(path);
        if ("image/jpeg".equals(type) || "image/jpg".equals(type)) return ".jpg";
        if ("image/png".equals(type) || "image/webp".equals(type)
                || "image/gif".equals(type) || "image/avif".equals(type)) return "." + type.substring(6);
        throw new IOException("EPUB 含不支持的图片格式：" + path);
    }

    private List<String> pages(String path, String type) throws IOException {
        boolean svg = "image/svg+xml".equals(type);
        if (!svg && !"application/xhtml+xml".equals(type) && !"text/html".equals(type)) {
            extension(path);
            return Collections.singletonList(path);
        }
        References refs = new References();
        if (svg) BookParser.parseXml(archive.read(path), refs, path);
        else BookParser.parseContentXml(archive.read(path), refs, path);
        if (refs.links.isEmpty() && (refs.bodyText || svg))
            throw new IOException("EPUB 含纯文字或无图片的矢量章节，请从普通文件入口导入：" + path);
        String base = BookParser.directoryOf(path);
        for (int i = 0; i < refs.links.size(); i++) {
            check();
            String image = BookParser.resolvePath(base, refs.links.get(i));
            extension(image);
            refs.links.set(i, image);
        }
        return refs.links;
    }

    /** 仅收集正文 img 或 SVG image，不执行脚本，不把标题、样式当成文字章节。 */
    private static final class References extends DefaultHandler {
        final List<String> links = new ArrayList<>();
        int depth, ignored, body;
        boolean bodyText;

        @Override public void startElement(String uri, String local, String q, Attributes a) throws SAXException {
            if (++depth > 256) throw new SAXException("EPUB XML 嵌套过深");
            if (ignored != 0) return;
            if ("script".equalsIgnoreCase(local) || "style".equalsIgnoreCase(local) || "head".equalsIgnoreCase(local)) {
                ignored = depth;
                return;
            }
            if ("body".equalsIgnoreCase(local)) body = depth;
            String ref;
            if ("img".equalsIgnoreCase(local)) ref = a.getValue("src");
            else if ("image".equalsIgnoreCase(local)) {
                ref = a.getValue("href");
                if (ref == null) ref = a.getValue("http://www.w3.org/1999/xlink", "href");
            } else return;
            if (ref == null || ref.trim().isEmpty()) throw new SAXException("EPUB 图片地址为空");
            if (links.size() >= ComicFlow.MAX_ENTRIES) throw new SAXException("漫画页数超过上限");
            links.add(ref.trim());
        }

        @Override public void characters(char[] chars, int start, int length) {
            if (ignored != 0 || body == 0 || bodyText) return;
            for (int i = start; i < start + length; i++) {
                if (!Character.isWhitespace(chars[i])) { bodyText = true; break; }
            }
        }

        @Override public void endElement(String uri, String local, String q) {
            if (ignored == depth) ignored = 0;
            if (body == depth) body = 0;
            depth--;
        }
    }

    /** 每次复用同一张图都重新计入输出预算；校验源 CRC 后才允许提交副本。 */
    public long copy(String name, OutputStream out, long remaining) throws IOException {
        String path = sources.get(name);
        if (path == null) throw new IOException("未知漫画页：" + name);
        ZipEntry entry = archive.entries.get(path);
        long size = archive.sizes.get(path);
        if (size > remaining) throw new IOException("漫画展开大小超过上限");
        CRC32 crc = new CRC32();
        long count = 0;
        try (InputStream in = archive.zip.getInputStream(entry)) {
            int n;
            while ((n = in.read(buffer)) != -1) {
                check();
                if (n > size - count) throw new IOException("EPUB 图片大小发生变化");
                out.write(buffer, 0, n);
                crc.update(buffer, 0, n);
                count += n;
            }
        }
        if (count != size || crc.getValue() != entry.getCrc()) throw new IOException("EPUB 图片校验失败：" + path);
        return count;
    }

    @Override public void close() throws IOException { archive.close(); }
}
