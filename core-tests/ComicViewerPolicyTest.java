import org.openleaf.reader.core.ComicViewerPolicy;
import org.openleaf.reader.core.ComicViewerPolicy.CropRect;
import org.openleaf.reader.core.ComicViewerPolicy.PageHalf;
import org.openleaf.reader.core.ComicViewerPolicy.VirtualPage;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Pure-JVM regression tests for ComicViewerPolicy (v0.74.0):
 * Webtoon padding/height estimation, auto-crop borders (white/black/uniform/guards),
 * double-page spread splitting (LTR/RTL + physical<->virtual mapping), and folder image sorting.
 */
public final class ComicViewerPolicyTest {
    private static int passed = 0;

    private static void check(boolean cond, String label) {
        if (!cond) throw new AssertionError("FAIL: " + label);
        passed++;
    }

    private static void checkEq(Object actual, Object expected, String label) {
        if (actual == null ? expected != null : !actual.equals(expected)) {
            throw new AssertionError("FAIL: " + label + " expected=" + expected + " actual=" + actual);
        }
        passed++;
    }

    public static void main(String[] args) {
        testWideSpreadDetection();
        testVirtualPagesLtrAndRtl();
        testHalfCropBounds();
        testSampleSizeAndWebtoonHelpers();
        testAutoCropWhiteBorder();
        testAutoCropBlackBorder();
        testAutoCropUniformSepiaBorder();
        testAutoCropGuards();
        testCropRectScaleTo();
        testFilterAndSortFolderImages();
        System.out.println("PASS ComicViewerPolicyTest (" + passed + " checks)");
    }

    private static void testWideSpreadDetection() {
        check(!ComicViewerPolicy.isWideSpread(0, 100), "zero width not wide");
        check(!ComicViewerPolicy.isWideSpread(100, 0), "zero height not wide");
        check(!ComicViewerPolicy.isWideSpread(800, 1200), "portrait not wide");
        check(!ComicViewerPolicy.isWideSpread(1000, 1000), "square not wide");
        check(!ComicViewerPolicy.isWideSpread(1190, 1000), "1.19 ratio below threshold");
        check(ComicViewerPolicy.isWideSpread(1200, 1000), "1.20 ratio is wide");
        check(ComicViewerPolicy.isWideSpread(2400, 1600), "2400x1600 spread is wide");
    }

    private static void testVirtualPagesLtrAndRtl() {
        int[] widths  = { 800, 2400, 900 };
        int[] heights = { 1200, 1600, 1300 };

        // Disabled split -> 1:1 FULL
        List<VirtualPage> noSplit = ComicViewerPolicy.buildVirtualPages(widths, heights, false, false);
        checkEq(noSplit.size(), 3, "noSplit size");
        checkEq(noSplit.get(1).half, PageHalf.FULL, "noSplit wide stays FULL");
        checkEq(noSplit.get(1).physicalIndex, 1, "noSplit physicalIndex");

        // LTR split -> index 1 becomes LEFT then RIGHT
        List<VirtualPage> ltr = ComicViewerPolicy.buildVirtualPages(widths, heights, true, false);
        checkEq(ltr.size(), 4, "LTR split size");
        checkEq(ltr.get(0).toString(), "0:FULL", "LTR p0");
        checkEq(ltr.get(1).toString(), "1:LEFT", "LTR p1 left");
        checkEq(ltr.get(2).toString(), "1:RIGHT", "LTR p1 right");
        checkEq(ltr.get(3).toString(), "2:FULL", "LTR p2");

        // RTL split -> index 1 becomes RIGHT then LEFT
        List<VirtualPage> rtl = ComicViewerPolicy.buildVirtualPages(widths, heights, true, true);
        checkEq(rtl.size(), 4, "RTL split size");
        checkEq(rtl.get(1).toString(), "1:RIGHT", "RTL p1 right first");
        checkEq(rtl.get(2).toString(), "1:LEFT", "RTL p1 left second");

        // Physical <-> Virtual roundtrip
        checkEq(ComicViewerPolicy.mapPhysicalToVirtual(rtl, 0), 0, "map p0->v0");
        checkEq(ComicViewerPolicy.mapPhysicalToVirtual(rtl, 1), 1, "map p1->v1");
        checkEq(ComicViewerPolicy.mapPhysicalToVirtual(rtl, 2), 3, "map p2->v3");
        checkEq(ComicViewerPolicy.mapPhysicalToVirtual(rtl, 99), 3, "map out-of-range clamps");
        checkEq(ComicViewerPolicy.mapVirtualToPhysical(rtl, 0), 0, "map v0->p0");
        checkEq(ComicViewerPolicy.mapVirtualToPhysical(rtl, 1), 1, "map v1->p1");
        checkEq(ComicViewerPolicy.mapVirtualToPhysical(rtl, 2), 1, "map v2->p1");
        checkEq(ComicViewerPolicy.mapVirtualToPhysical(rtl, 3), 2, "map v3->p2");

        // Cache keys differ by half & autoCrop
        check(!rtl.get(1).cacheKey(false).equals(rtl.get(2).cacheKey(false)), "half cacheKey distinct");
        check(!rtl.get(1).cacheKey(false).equals(rtl.get(1).cacheKey(true)), "autoCrop cacheKey distinct");
    }

    private static void testHalfCropBounds() {
        check(Arrays.equals(ComicViewerPolicy.halfCropBounds(2000, 1400, PageHalf.FULL), new int[]{0, 0, 2000, 1400}), "FULL bounds");
        check(Arrays.equals(ComicViewerPolicy.halfCropBounds(2000, 1400, PageHalf.LEFT), new int[]{0, 0, 1000, 1400}), "LEFT bounds");
        check(Arrays.equals(ComicViewerPolicy.halfCropBounds(2000, 1400, PageHalf.RIGHT), new int[]{1000, 0, 2000, 1400}), "RIGHT bounds");
    }

    private static void testSampleSizeAndWebtoonHelpers() {
        checkEq(ComicViewerPolicy.computeSampleSize(800, 1200, 2048), 1, "normal page sample=1");
        checkEq(ComicViewerPolicy.computeSampleSize(4096, 2000, 2048), 2, "4096 page sample=2");
        checkEq(ComicViewerPolicy.computeSampleSize(8192, 4000, 2048), 4, "8192 page sample=4");

        checkEq(ComicViewerPolicy.clampWebtoonPaddingPercent(-5), 0, "clamp low padding");
        checkEq(ComicViewerPolicy.clampWebtoonPaddingPercent(10), 10, "keep valid padding");
        checkEq(ComicViewerPolicy.clampWebtoonPaddingPercent(50), 25, "clamp high padding");
        checkEq(ComicViewerPolicy.webtoonSidePaddingPx(1000, 10), 100, "10% of 1000px = 100px");

        checkEq(ComicViewerPolicy.estimateWebtoonItemHeightPx(800, 1600, PageHalf.FULL, 1000), 2000, "full aspect height");
        checkEq(ComicViewerPolicy.estimateWebtoonItemHeightPx(2000, 1500, PageHalf.LEFT, 1000), 1500, "half aspect height");
        checkEq(ComicViewerPolicy.estimateWebtoonItemHeightPx(0, 0, PageHalf.FULL, 1000), 1350, "unknown aspect fallback");
    }

    private static int[] makeSolid(int w, int h, int color) {
        int[] px = new int[w * h];
        Arrays.fill(px, color);
        return px;
    }

    private static void fillRect(int[] px, int w, int l, int t, int r, int b, int color) {
        for (int y = t; y < b; y++) {
            for (int x = l; x < r; x++) {
                px[y * w + x] = color;
            }
        }
    }

    private static void testAutoCropWhiteBorder() {
        int w = 100, h = 100;
        int[] px = makeSolid(w, h, 0xFFFFFFFF);
        fillRect(px, w, 12, 10, 88, 90, 0xFF222222);
        CropRect r = ComicViewerPolicy.detectCropRect(px, w, h);
        check(r.cropped, "white border cropped");
        checkEq(r.left, 12, "white left");
        checkEq(r.top, 10, "white top");
        checkEq(r.right, 88, "white right");
        checkEq(r.bottom, 90, "white bottom");
    }

    private static void testAutoCropBlackBorder() {
        int w = 100, h = 100;
        int[] px = makeSolid(w, h, 0xFF050505);
        fillRect(px, w, 15, 8, 85, 92, 0xFFEAEAEA);
        CropRect r = ComicViewerPolicy.detectCropRect(px, w, h);
        check(r.cropped, "black border cropped");
        checkEq(r.left, 15, "black left");
        checkEq(r.top, 8, "black top");
        checkEq(r.right, 85, "black right");
        checkEq(r.bottom, 92, "black bottom");
    }

    private static void testAutoCropUniformSepiaBorder() {
        int w = 100, h = 100;
        int[] px = makeSolid(w, h, 0xFFD8CCB8);
        fillRect(px, w, 10, 10, 90, 90, 0xFF203050);
        CropRect r = ComicViewerPolicy.detectCropRect(px, w, h);
        check(r.cropped, "uniform sepia border cropped");
        checkEq(r.left, 10, "sepia left");
        checkEq(r.right, 90, "sepia right");
    }

    private static void testAutoCropGuards() {
        // Pure blank white page should NOT collapse to empty -> guard returns full
        int[] blank = makeSolid(100, 100, 0xFFFFFFFF);
        CropRect blankRect = ComicViewerPolicy.detectCropRect(blank, 100, 100);
        check(!blankRect.cropped, "blank page not cropped");
        checkEq(blankRect.width(), 100, "blank full width");

        // Full-bleed dark art (no border) should NOT crop
        int[] fullBleed = makeSolid(100, 100, 0xFF406080);
        for (int y = 0; y < 100; y++) {
            for (int x = 0; x < 100; x++) {
                fullBleed[y * 100 + x] = ((x + y) % 2 == 0) ? 0xFF202020 : 0xFFCCCCCC;
            }
        }
        CropRect bleedRect = ComicViewerPolicy.detectCropRect(fullBleed, 100, 100);
        check(!bleedRect.cropped, "full-bleed art not cropped");
    }

    private static void testCropRectScaleTo() {
        CropRect sample = new CropRect(10, 20, 90, 80, true);
        CropRect scaled = sample.scaleTo(1000, 2000, 100, 100);
        check(scaled.cropped, "scaled stays cropped");
        checkEq(scaled.left, 100, "scaled left");
        checkEq(scaled.top, 400, "scaled top");
        checkEq(scaled.right, 900, "scaled right");
        checkEq(scaled.bottom, 1600, "scaled bottom");
    }

    private static void testFilterAndSortFolderImages() {
        List<String> raw = Arrays.asList(
                "page_10.jpg", "page_2.jpg", ".DS_Store", "._page_1.jpg",
                "notes.txt", "page_1.png", "cover.webp", ""
        );
        List<String> sorted = ComicViewerPolicy.filterAndSortFolderImages(raw);
        checkEq(sorted, Arrays.asList("cover.webp", "page_1.png", "page_2.jpg", "page_10.jpg"),
                "folder images filtered and naturally sorted");
        checkEq(ComicViewerPolicy.filterAndSortFolderImages(Collections.emptyList()).size(), 0,
                "empty folder returns empty");
        checkEq(ComicViewerPolicy.filterAndSortFolderImages(Arrays.asList(
                        "第10话/10.jpg", "第2话/10.jpg", "第2话/2.jpg", ".cache/1.jpg", "第1话/note.txt")),
                Arrays.asList("第2话/2.jpg", "第2话/10.jpg", "第10话/10.jpg"),
                "nested images stay together and sort by their complete natural path");
    }
}
