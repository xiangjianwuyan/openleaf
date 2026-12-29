package org.openleaf.reader.core;

import java.io.File;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/** Read-back invariant for a published directory of decoded-package pages. */
public final class ComicCacheFiles {
    private ComicCacheFiles() {}

    // v6 及更早版本可能因未读取 Unicode Path 而漏页或分错章。只重建可再生的页缓存，
    // 不更改归档键与书库指纹；页序未变的章节仍能匹配历史进度。
    private static final String READY = "complete.v7";

    /** A single-byte marker is published only after the index and all pages are written. */
    public static void publish(File directory, boolean split) throws java.io.IOException {
        java.nio.file.Files.write(new File(directory, READY).toPath(), new byte[]{(byte) (split ? 2 : 1)});
    }

    public static boolean publishedAs(File directory, boolean split) {
        try (java.io.InputStream input = new java.io.FileInputStream(new File(directory, READY))) {
            return input.read() == (split ? 2 : 1) && input.read() == -1;
        } catch (java.io.IOException invalid) {
            return false;
        }
    }

    public static File[] completePages(File directory, int expected) {
        if (expected <= 0 || expected > ComicFlow.MAX_ENTRIES) return null;
        File[] pages = directory.listFiles((dir, name) -> name.endsWith(".img"));
        if (pages == null || pages.length != expected) return null;
        Arrays.sort(pages, Comparator.comparing(File::getName));
        for (int i = 0; i < pages.length; i++) {
            File page = pages[i];
            if (!page.getName().equals(String.format(Locale.ROOT, "%06d.img", i))
                    || !page.isFile() || page.length() == 0) return null;
        }
        return pages;
    }
}
