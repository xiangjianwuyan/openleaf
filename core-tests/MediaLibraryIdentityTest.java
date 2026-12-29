package org.openleaf.reader;

import org.openleaf.reader.core.MediaLibraryIdentity;

import java.util.Locale;

/**
 * 文件名：MediaLibraryIdentityTest.java
 * 所属模块：纯 JVM / 本地统一媒体库测试
 * 文件职责：验证媒体条目身份、物理位置键和跨区域搜索键的稳定边界。
 */
public final class MediaLibraryIdentityTest {
    private static int passed;

    public static void main(String[] args) {
        stableItemIds();
        namespacesDoNotCollide();
        invalidItemIdsAreRejected();
        cueLocationsShareOnePhysicalKey();
        locationKeyHidesUri();
        emptyLocationIsRejected();
        searchTextUsesNfkcAndRootLocale();
        System.out.println("PASS MediaLibraryIdentityTest (" + passed + " checks)");
    }

    private static void stableItemIds() {
        String first = MediaLibraryIdentity.itemId("audio", "track-1");
        String second = MediaLibraryIdentity.itemId("audio", "track-1");
        check(first.equals(second), "相同类型和消费器 ID 必须生成稳定条目 ID");
    }

    private static void namespacesDoNotCollide() {
        String book = MediaLibraryIdentity.itemId("book", "same-id");
        String audio = MediaLibraryIdentity.itemId("audio", "same-id");
        check(!book.equals(audio), "不同媒体类型的相同消费器 ID 不得碰撞");
        check(book.startsWith("book://v1_"), "书籍 ID 应包含类型命名空间");
        check(audio.startsWith("audio://v1_"), "音频 ID 应包含类型命名空间");
    }

    private static void invalidItemIdsAreRejected() {
        expectInvalid(() -> MediaLibraryIdentity.itemId(null, "id"), "空类型必须拒绝");
        expectInvalid(() -> MediaLibraryIdentity.itemId("unknown", "id"), "未知类型必须拒绝");
        expectInvalid(() -> MediaLibraryIdentity.itemId("book", "  "), "空消费器 ID 必须拒绝");
    }

    private static void cueLocationsShareOnePhysicalKey() {
        String base = "content://provider/document/track.flac";
        String firstTrack = base + "#cue=1&start=0&end=1000";
        String secondTrack = base + "#cue=2&start=1000&end=2000";
        check(MediaLibraryIdentity.locationKey(base).equals(MediaLibraryIdentity.locationKey(firstTrack)),
                "整轨和 CUE 分轨必须映射到同一物理位置键");
        check(MediaLibraryIdentity.locationKey(firstTrack).equals(MediaLibraryIdentity.locationKey(secondTrack)),
                "同一音频文件的不同 CUE 分轨必须共享物理位置键");
    }

    private static void locationKeyHidesUri() {
        String uri = "content://provider/document/private-track.flac";
        String key = MediaLibraryIdentity.locationKey(uri);
        check(key.startsWith("location://v1_"), "物理位置键应带版本命名空间");
        check(!key.contains(uri), "物理位置键不得包含 URI 原文");
        check(key.equals(MediaLibraryIdentity.locationKey(uri)), "相同 URI 必须生成稳定位置键");
    }

    private static void emptyLocationIsRejected() {
        check("".equals(MediaLibraryIdentity.locationKey(null)), "空 URI 应返回明确的无效键");
        check("".equals(MediaLibraryIdentity.locationKey("  ")), "空白 URI 应返回明确的无效键");
    }

    private static void searchTextUsesNfkcAndRootLocale() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr", "TR"));
            String normalized = MediaLibraryIdentity.normalizeSearchText(" ＡＢＣ ");
            check("abc".equals(normalized), "搜索键应执行 NFKC 与区域无关小写");
            check("i".equals(MediaLibraryIdentity.normalizeSearchText("I")),
                    "搜索键不得受土耳其系统区域影响");
            check("".equals(MediaLibraryIdentity.normalizeSearchText(null)), "空元数据应产生空搜索键");
        } finally {
            Locale.setDefault(original);
        }
    }

    private static void expectInvalid(Runnable action, String message) {
        try {
            action.run();
            throw new AssertionError(message);
        } catch (IllegalArgumentException expected) {
            passed++;
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        passed++;
    }
}
