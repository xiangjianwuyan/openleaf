package org.openleaf.reader;

import org.junit.Test;

import static org.junit.Assert.*;

/** EPUB 书签锚点的兼容格式与视口快照测试。 */
public final class AnnotationStoreTest {
    @Test public void legacyTextAnchorKeepsSixSegmentFormat() {
        AnnotationStore.Anchor anchor =
                new AnnotationStore.Anchor(2, 10, 20, 2, 123, "摘录");

        String serialized = anchor.serialize();
        AnnotationStore.Anchor parsed = AnnotationStore.Anchor.parse(serialized);

        assertNotNull(parsed);
        assertEquals(6, serialized.split("\\|", -1).length);
        assertEquals("摘录", parsed.quote);
        assertEquals("", parsed.cfiPath);
        assertFalse(parsed.hasViewport);
    }

    @Test public void epubCfiKeepsSevenSegmentCompatibility() {
        AnnotationStore.Anchor anchor =
                new AnnotationStore.Anchor(1, 4, 5, 1, -1, "书签", "ocfcfi:v1:s1:/4/2:7");

        AnnotationStore.Anchor parsed = AnnotationStore.Anchor.parse(anchor.serialize());

        assertNotNull(parsed);
        assertEquals(7, anchor.serialize().split("\\|", -1).length);
        assertEquals(anchor.cfiPath, parsed.cfiPath);
        assertFalse(parsed.hasViewport);
    }

    @Test public void epubBookmarkRoundTripsViewportSnapshot() {
        AnnotationStore.Anchor anchor =
                new AnnotationStore.Anchor(3, 0, 1, 3, -1, "书签",
                        "ocfcfi:v1:s3:/6/4:12", true, false, 0, 987);

        String serialized = anchor.serialize();
        AnnotationStore.Anchor parsed = AnnotationStore.Anchor.parse(serialized);

        assertNotNull(parsed);
        assertEquals(10, serialized.split("\\|", -1).length);
        assertTrue(parsed.hasViewport);
        assertFalse(parsed.paged);
        assertEquals(987, parsed.scroll);
        assertEquals(anchor.cfiPath, parsed.cfiPath);
    }

    @Test public void invalidViewportValuesAreClamped() {
        AnnotationStore.Anchor anchor =
                new AnnotationStore.Anchor(0, 0, 1, 0, -1, "书签", "cfi", true, true, -4, -8);

        AnnotationStore.Anchor parsed = AnnotationStore.Anchor.parse(anchor.serialize());

        assertNotNull(parsed);
        assertEquals(0, parsed.page);
        assertEquals(0, parsed.scroll);
    }

    /**
     * 书签与内容标注共用存储，但只能由内容标注进入正文渲染和标注列表。
     */
    @Test public void recordClassificationKeepsBookmarksOutOfAnnotationPath() {
        AnnotationStore.Anchor anchor =
                new AnnotationStore.Anchor(0, 3, 4, 0, -1, "摘录", "cfi");
        AnnotationStore.Record bookmark = new AnnotationStore.Record(
                "bookmark", AnnotationStore.TYPE_BOOKMARK, 0xFFFFB347, "", "highlight",
                1L, 1L, anchor);
        AnnotationStore.Record highlight = new AnnotationStore.Record(
                "highlight", AnnotationStore.TYPE_HIGHLIGHT, 0xFF66CCFF, "", "highlight",
                1L, 1L, anchor);

        assertTrue(AnnotationStore.isBookmark(bookmark));
        assertFalse(AnnotationStore.isContentAnnotation(bookmark));
        assertFalse(AnnotationStore.isBookmark(highlight));
        assertTrue(AnnotationStore.isContentAnnotation(highlight));
        assertFalse(AnnotationStore.isContentAnnotation(null));
    }
}
