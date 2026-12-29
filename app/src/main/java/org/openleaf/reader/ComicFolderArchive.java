/**
 * 文件名：ComicFolderArchive.java
 * 所属模块：Android / 本地漫画导入
 * 文件职责：把授权目录或 ZIP 内的一册图片按相同顺序写成 CBZ，使两种导入方式共享书籍指纹。
 */
package org.openleaf.reader;

import org.openleaf.reader.core.ComicFlow;
import org.openleaf.reader.core.ComicInfo;
import org.openleaf.reader.core.ComicViewerPolicy;
import org.openleaf.reader.core.VeneraComicsFormat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 只保存当前一册的可选清单位置，不把图片或整批书目读入内存。 */
final class ComicFolderArchive<T> {
    private T metadata, info;
    private boolean sawMetadata, sawInfo;

    /** 同层大小写重名时忽略该类书目信息，结果不能取决于提供器枚举顺序。 */
    void sidecar(String name, T source) {
        if ("metadata.json".equalsIgnoreCase(name)) {
            metadata = sawMetadata ? null : source;
            sawMetadata = true;
        } else if ("ComicInfo.xml".equalsIgnoreCase(name)) {
            info = sawInfo ? null : source;
            sawInfo = true;
        }
    }

    /** 来源按实际读取量执行上限并返回字节数。取消必须抛出，不能伪装成文件结束。 */
    interface Copy<S> {
        long transfer(S source, OutputStream output, long limit) throws IOException;
    }

    private byte[] optional(T source, long limit, Copy<T> copy) {
        if (source == null) return null;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            return copy.transfer(source, bytes, limit) > 0 ? bytes.toByteArray() : null;
        } catch (IOException | SecurityException unavailable) {
            // 可选清单不可读、损坏或过大时仍允许按普通图片目录阅读。
            return null;
        }
    }

    /** 调用方负责删除失败或取消时的临时文件。条目时间固定，清单和正文均使用书根相对路径。 */
    void write(File file, List<String> images, Copy<T> sidecars, Copy<String> pages) throws IOException {
        List<String> ordered = ComicViewerPolicy.filterAndSortFolderImages(images);
        if (ordered.isEmpty()) throw new IOException("文件夹内未找到可用漫画图片");
        byte[] xml = optional(info, ComicInfo.MAX_XML_BYTES, sidecars);
        if (ordered.size() + (xml == null ? 1 : 2) > ComicFlow.MAX_ENTRIES)
            throw new IOException("单本漫画条目数超过上限");
        byte[] json = optional(metadata, VeneraComicsFormat.MAX_METADATA_BYTES, sidecars);
        VeneraComicMetadata book = new VeneraComicMetadata();
        if (json != null) book.capture("metadata.json").write(json);
        // Next 只用 JSON 恢复书目和章表。先合并同一本的 XML，写包时仍保留原始 XML 中的简介等字段。
        if (xml != null) book.capture("ComicInfo.xml").write(xml);
        byte[] marker = book.folderMarker(ordered);
        writePrepared(file, ordered, marker, xml, pages);
    }

    /** 已排序的图片目录和按书脊排好的 EPUB 共用确定性写包及逐页容量限制。 */
    static void writePrepared(File file, List<String> ordered, byte[] marker, byte[] xml, Copy<String> pages)
            throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            // 没有清单也保留空标记，以便现有阅读器识别书根下的独立封面。
            begin(zip, "metadata.json");
            zip.write(marker);
            zip.closeEntry();
            if (xml != null) {
                begin(zip, "ComicInfo.xml");
                zip.write(xml);
                zip.closeEntry();
            }
            long remaining = ComicFlow.MAX_UNCOMPRESSED - marker.length - (xml == null ? 0 : xml.length);
            for (String name : ordered) {
                begin(zip, name);
                remaining -= pages.transfer(name, zip, Math.min(remaining, ComicFlow.MAX_ENTRY_BYTES));
                zip.closeEntry();
            }
        }
    }

    private static void begin(ZipOutputStream zip, String name) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0L);
        zip.putNextEntry(entry);
    }
}
