/**
 * 文件名：EpubComicImport.java
 * 所属模块：Android / 漫画文件导入
 * 文件职责：将已校验的 EPUB 图片索引写成书库支持的 Next 平铺 CBZ，不保留源文档授权。
 */
package org.openleaf.reader;

import org.json.JSONObject;
import org.openleaf.reader.core.EpubComic;
import org.openleaf.reader.core.VeneraComicsFormat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.function.BiConsumer;

/** 调用方管理暂存文件的生命周期。任何一页出错都不能将半本书交给书库。 */
final class EpubComicImport {
    private EpubComicImport() {}

    /** 进度以正文页计，独立封面不占页码。长书最多约每百分之一通知一次主线程。 */
    static void write(File source, File staged, Runnable check, BiConsumer<Integer, Integer> progress)
            throws IOException {
        try (EpubComic book = EpubComic.open(source, check)) {
            byte[] marker = metadata(book);
            int[] completed = {0};
            ComicFolderArchive.writePrepared(staged, book.images, marker, null, (name, out, limit) -> {
                long size = book.copy(name, out, limit);
                int count = ++completed[0];
                if (count == book.pageCount || count < book.pageCount && count % Math.max(1, book.pageCount / 100) == 0)
                    progress.accept(count, book.pageCount);
                return size;
            });
            check.run();
        }
    }

    /** 章首页转换为从 1 开始、包含末页的区间。无标题时由书架回退文件名，重命名不影响指纹。 */
    private static byte[] metadata(EpubComic book) {
        StringBuilder json = VeneraComicMetadata.bookFields(book.title, book.author, Collections.emptyList());
        if (book.sharedCover != null) {
            if (json.length() > 1) json.append(',');
            json.append("\"cover\":").append(JSONObject.quote(book.sharedCover));
        }
        int fields = json.length();
        if (!book.chapters.isEmpty()) {
            if (fields > 1) json.append(',');
            json.append("\"chapters\":[");
            Map.Entry<Integer, String> previous = null;
            for (Map.Entry<Integer, String> current : book.chapters.entrySet()) {
                if (previous != null) VeneraComicMetadata.appendRange(json, previous.getValue(),
                        previous.getKey(), current.getKey() - 1);
                previous = current;
            }
            VeneraComicMetadata.appendRange(json, previous.getValue(), previous.getKey(), book.pageCount);
            json.append(']');
        }
        byte[] result = json.append('}').toString().getBytes(StandardCharsets.UTF_8);
        return result.length <= VeneraComicsFormat.MAX_METADATA_BYTES ? result
                : (json.substring(0, fields) + "}").getBytes(StandardCharsets.UTF_8);
    }
}
