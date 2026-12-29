package org.openleaf.reader;

import org.openleaf.reader.core.MediaImportPolicy;

/**
 * 文件名：MediaImportPolicyTest.java
 * 所属模块：纯 JVM / 本地媒体导入测试
 * 文件职责：验证支持格式分类及扩展名与 MIME 冲突时的稳定优先级。
 */
public final class MediaImportPolicyTest {
    private static int passed;

    private static void expect(MediaImportPolicy.Kind expected, String name, String mime, String label) {
        MediaImportPolicy.Kind actual = MediaImportPolicy.kindFor(name, mime);
        if (actual != expected) {
            throw new AssertionError(label + ": expected " + expected + ", got " + actual);
        }
        passed++;
    }

    public static void main(String[] args) {
        expect(MediaImportPolicy.Kind.BOOK, "notes.TXT", null, "TXT is a book");
        expect(MediaImportPolicy.Kind.BOOK, "notes.md", "text/markdown", "MD is a book");
        expect(MediaImportPolicy.Kind.BOOK, "novel.epub", "application/epub+zip", "EPUB is a book");
        expect(MediaImportPolicy.Kind.BOOK, "scan.pdf", "application/pdf", "PDF is a book");
        expect(MediaImportPolicy.Kind.BOOK, "novel.mobi", null, "MOBI is a book");
        expect(MediaImportPolicy.Kind.BOOK, "novel.prc", null, "PRC is a book");
        expect(MediaImportPolicy.Kind.BOOK, "novel.azw", null, "AZW is a book");
        expect(MediaImportPolicy.Kind.BOOK, "novel.azw3", null, "AZW3 is a book");
        expect(MediaImportPolicy.Kind.UNSUPPORTED, "novel.azw4", null, "unsupported AZW4 stays unsupported");

        expect(MediaImportPolicy.Kind.COMIC, "issue.cbz", null, "CBZ is a comic");
        expect(MediaImportPolicy.Kind.COMIC, "issue.zip", "application/zip", "ZIP is a comic archive");
        expect(MediaImportPolicy.Kind.COMIC, "issue.cbr", null, "CBR is a comic");
        expect(MediaImportPolicy.Kind.COMIC, "issue.rar", null, "RAR is a comic archive");

        for (String extension : new String[]{"mp3", "flac", "wav", "m4a", "aac", "ogg",
                "opus", "wma", "ape", "alac", "mka", "amr"}) {
            expect(MediaImportPolicy.Kind.AUDIO, "track." + extension, null, extension + " is audio");
        }
        for (String extension : new String[]{"3gp", "avi", "m4v", "mkv", "mov", "mp4",
                "mpeg", "mpg", "ts", "webm", "wmv"}) {
            expect(MediaImportPolicy.Kind.VIDEO, "clip." + extension, null, extension + " is video");
        }

        expect(MediaImportPolicy.Kind.BOOK, "document.epub", "video/mp4",
                "recognized extension wins conflicting MIME");
        expect(MediaImportPolicy.Kind.UNSUPPORTED, "novel.azw4", "application/epub+zip",
                "explicitly unsupported AZW4 cannot be rescued by MIME");
        expect(MediaImportPolicy.Kind.AUDIO, "track.mp3", "video/mp4",
                "known audio extension wins conflicting MIME");
        expect(MediaImportPolicy.Kind.AUDIO, "recording.unknown", "audio/flac",
                "audio MIME classifies unknown extension");
        expect(MediaImportPolicy.Kind.VIDEO, "recording.unknown", "video/mp4",
                "video MIME classifies unknown extension");
        expect(MediaImportPolicy.Kind.BOOK, "document.unknown", "application/pdf",
                "book MIME classifies unknown extension");
        expect(MediaImportPolicy.Kind.UNSUPPORTED, "archive.unknown", "application/octet-stream",
                "generic MIME does not imply support");
        expect(MediaImportPolicy.Kind.UNSUPPORTED, "unknown.xyz", null, "unknown format is unsupported");
        expect(MediaImportPolicy.Kind.UNSUPPORTED, null, null, "missing name and MIME are unsupported");

        System.out.println("MediaImportPolicyTest: " + passed + " checks passed");
    }
}
