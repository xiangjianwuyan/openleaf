import org.openleaf.reader.core.AudioCapability;
import org.openleaf.reader.core.DegradationKind;
import org.openleaf.reader.core.DegradationPolicy;
import org.openleaf.reader.core.DegradationReporter;
import org.openleaf.reader.core.SparseByteTolerance;

/**
 * 纯 JVM 单元测试：验证降级上报器、音效降级策略统一接口及稀疏坏字节容错边界。
 */
public final class DegradationReporterTest {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testReporterEmptyAndSingle();
        testReporterMultipleAndDedup();
        testAudioCapabilityPolicyBridge();
        testSparseByteToleranceBounds();
        System.out.println("DegradationReporterTest: " + passed + " passed, " + failed + " failed");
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

    private static void testReporterEmptyAndSingle() {
        DegradationReporter r = new DegradationReporter();
        check("empty hasDegradations false", !r.hasDegradations());
        check("empty summary empty", r.summaryMessage().isEmpty());
        check("empty codes empty", r.codes().isEmpty());

        r.record(DegradationKind.READING_STATS_UNAVAILABLE, new IllegalStateException("db locked"));
        check("single hasDegradations true", r.hasDegradations());
        check("single count 1", r.count() == 1);
        check("single code matches", r.codes().size() == 1 && "reading_stats".equals(r.codes().get(0)));
        check("single summary uses default message",
                DegradationKind.READING_STATS_UNAVAILABLE.defaultMessage().equals(r.summaryMessage()));
    }

    private static void testReporterMultipleAndDedup() {
        DegradationReporter r = new DegradationReporter();
        r.record(DegradationKind.IDEAS_UNAVAILABLE, new RuntimeException("err1"));
        r.record(DegradationKind.IDEAS_UNAVAILABLE, new RuntimeException("err2"));
        check("duplicate kind deduped", r.count() == 1);

        r.record(DegradationKind.MUSIC_LIBRARY_UNAVAILABLE, new RuntimeException("err3"));
        check("two distinct kinds", r.count() == 2);
        check("multi summary mentions count", r.summaryMessage().contains("2 项"));
    }

    private static void testAudioCapabilityPolicyBridge() {
        DegradationPolicy degraded = AudioCapability.of(AudioCapability.classify(false, true, false));
        check("audio non-pcm degraded", degraded.isDegraded());
        check("audio degraded notify once", degraded.shouldNotifyOnce());
        check("audio degraded kind", degraded.kind() == DegradationKind.AUDIO_DSP);
        check("audio degraded message non-empty", !degraded.userMessage().isEmpty());

        DegradationPolicy supported = AudioCapability.of(AudioCapability.classify(true, true, true));
        check("audio pcm supported not degraded", !supported.isDegraded());
        check("audio supported message empty", supported.userMessage().isEmpty());

        DegradationReporter r = new DegradationReporter();
        r.recordIfDegraded(supported, "ok");
        check("supported not recorded", !r.hasDegradations());
        r.recordIfDegraded(degraded, "non-pcm");
        check("degraded recorded", r.hasDegradations() && r.count() == 1);
    }

    private static void testSparseByteToleranceBounds() {
        SparseByteTolerance p = SparseByteTolerance.DEFAULT;
        check("zero replacements tolerated", p.tolerate(10, 0, 0));
        check("sparse 1 in 1000 tolerated", p.tolerate(1000, 1, 0));
        check("too short rejected", !p.tolerate(50, 1, 0));
        check("ratio over 1% rejected", !p.tolerate(1000, 11, 0));
        check("over maxReplacements rejected", !p.tolerate(10_000_000L, 4097L, 0));
        check("excessive control chars rejected", !p.tolerate(1000, 1, 6));
        check("within 0.5% control chars tolerated", p.tolerate(1000, 1, 5));
    }
}
