import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.openleaf.reader.core.VideoGesturePolicy;
import org.openleaf.reader.core.VideoResumePolicy;
import org.openleaf.reader.core.VideoResumePolicy.Entry;

/**
 * 纯 JVM 单元测试：验证视频断点续播键生成、完播判定、编解码及 LRU 淘汰策略。
 */
public final class VideoResumePolicyTest {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testMediaKey();
        testCompletionAndResume();
        testEncodeDecode();
        testPreferenceFiltering();
        testLruEviction();
        System.out.println("VideoResumePolicyTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
        } else {
            failed++;
            System.err.println("FAIL: " + name);
        }
    }

    private static void testMediaKey() {
        check("empty uri returns empty key", VideoResumePolicy.mediaKey("   ").isEmpty());
        String k1 = VideoResumePolicy.mediaKey("content://com.android.externalstorage/document/video1.mp4");
        String k2 = VideoResumePolicy.mediaKey("content://com.android.externalstorage/document/video1.mp4");
        String k3 = VideoResumePolicy.mediaKey("content://com.android.externalstorage/document/video2.mp4");
        check("mediaKey deterministic", k1.equals(k2));
        check("mediaKey distinct for different uri", !k1.equals(k3));
        check("mediaKey has v_ prefix and length 26", k1.startsWith("v_") && k1.length() == 26);
        check("mediaKey hides plaintext filename", !k1.contains("video1"));
    }

    private static void testCompletionAndResume() {
        check("below 3s persists 0", VideoResumePolicy.positionToPersist(2_500L, 120_000L) == 0L);
        check("mid video persists exact", VideoResumePolicy.positionToPersist(45_000L, 120_000L) == 45_000L);
        check("95% marks completed", VideoResumePolicy.isCompleted(95_000L, 100_000L));
        check("95% persists 0", VideoResumePolicy.positionToPersist(95_000L, 100_000L) == 0L);
        check("long video last 10s marks completed", VideoResumePolicy.isCompleted(592_000L, 600_000L));
        check("short video 10s before end not completed if <95%", !VideoResumePolicy.isCompleted(20_000L, 30_000L));
        check("resolveResumePosition returns saved",
                VideoResumePolicy.resolveResumePosition(30_000L, 120_000L) == 30_000L);
        check("resolveResumePosition resets completed to 0",
                VideoResumePolicy.resolveResumePosition(118_000L, 120_000L) == 0L);
        check("resolveResumePosition resets invalid duration to 0",
                VideoResumePolicy.resolveResumePosition(30_000L, 0L) == 0L);
    }

    private static void testEncodeDecode() {
        Entry e = new Entry(123_456L, 1_700_000_000_000L, 1.5f, VideoGesturePolicy.RESIZE_ZOOM);
        String raw = VideoResumePolicy.encode(e);
        Entry decoded = VideoResumePolicy.decode(raw);
        check("decode non-null", decoded != null);
        check("decoded position matches", decoded != null && decoded.positionMs == 123_456L);
        check("decoded updatedAt matches", decoded != null && decoded.updatedAtMs == 1_700_000_000_000L);
        check("decoded speed matches", decoded != null && Math.abs(decoded.speed - 1.5f) < 0.01f);
        check("decoded resize matches", decoded != null && decoded.resizeMode == VideoGesturePolicy.RESIZE_ZOOM);

        check("corrupted string returns null", VideoResumePolicy.decode("v1|bad|1|1.0|0") == null);
        check("unknown version returns null", VideoResumePolicy.decode("v2|10|20|1.0|0") == null);
        check("negative pos returns null", VideoResumePolicy.decode("v1|-5|20|1.0|0") == null);
    }

    private static void testPreferenceFiltering() {
        Map<String, Object> values = new HashMap<>();
        values.put("v_old", VideoResumePolicy.encode(new Entry(10_000L, 100L, 1f, 0)));
        values.put("v_new", VideoResumePolicy.encode(new Entry(20_000L, 200L, 1f, 0)));
        values.put("theme", "dark");
        values.put("reader_font_size", 18);
        values.put("v_corrupt", "not-a-video-entry");
        Map<String, Long> timestamps = VideoResumePolicy.validEntryTimestamps(values);
        check("preference filter keeps valid video entries only",
                timestamps.size() == 2 && timestamps.get("v_old") == 100L && timestamps.get("v_new") == 200L);
    }

    private static void testLruEviction() {
        Map<String, Long> map = new HashMap<>();
        map.put("v_c", 300L);
        map.put("v_a", 100L);
        map.put("v_b", 100L);
        map.put("v_d", 400L);

        check("under cap evicts none", VideoResumePolicy.keysToEvict(map, 4).isEmpty());
        List<String> evict = VideoResumePolicy.keysToEvict(map, 2);
        check("over cap by 2 evicts 2 oldest deterministically",
                evict.size() == 2 && "v_a".equals(evict.get(0)) && "v_b".equals(evict.get(1)));
    }
}
