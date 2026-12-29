package org.openleaf.reader.core;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

/** A persisted index must not bypass a format's current chapter limit. */
public final class BookIndexCacheLimitTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("openleaf-index-cache-limit-");
        try {
            String key = "stale-epub";
            File bin = File.createTempFile("source-", ".bin", root.toFile());
            Files.write(bin.toPath(), new byte[]{0});
            LazyChapterBook.Section[] sections =
                    new LazyChapterBook.Section[BookParser.MAX_EPUB_CHAPTERS + 1];
            long[] offsets = new long[sections.length];
            int[] byteLengths = new int[sections.length];
            for (int i = 0; i < sections.length; i++) {
                sections[i] = new LazyChapterBook.Section(
                        "chapter", "spine:0:" + i, 0, -1, 0, 0);
            }

            File cachedBin = BookIndexCache.commit(root.toFile(), key, bin, "book", sections,
                    offsets, byteLengths, Collections.emptyList());
            check(cachedBin != null && cachedBin.isFile(), "persist oversized EPUB cache fixture");
            File meta = new File(cachedBin.getParentFile(), key + ".meta");
            check(meta.isFile(), "metadata fixture committed");

            check(BookIndexCache.load(root.toFile(), key, BookParser.MAX_TEXT_CHAPTERS) != null,
                    "20,001 chapters remain within the text-format limit");
            BookIndexCache.Entry loaded = BookIndexCache.load(
                    root.toFile(), key, BookParser.MAX_EPUB_CHAPTERS);
            check(loaded == null, "20,001-chapter EPUB cache is rejected under the 20,000 limit");
            check(!meta.exists() && !cachedBin.exists(), "rejected stale cache is removed");
            System.out.println("PASS oversized EPUB persistent cache rejected and removed");
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>) paths.sorted(java.util.Comparator.reverseOrder())::iterator) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
