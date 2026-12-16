import org.openleaf.reader.core.TtsVoiceFilter;
import org.openleaf.reader.core.TtsVoiceFilter.VoiceOption;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** P3 TTS 音色筛选与回退契约测试（纯 JVM）。 */
public class TtsVoiceFilterTest {
    public static void main(String[] args) {
        List<VoiceOption> input = Arrays.asList(
                new VoiceOption("en-us-net", "en-US", false, 400),
                new VoiceOption("zh-cn-net", "zh-CN", false, 500),
                new VoiceOption("en-us-local", "en-US", true, 400),
                new VoiceOption("zh-cn-local-low", "zh-CN", true, 200),
                new VoiceOption("zh-cn-local-hi", "zh-CN", true, 400),
                new VoiceOption("zh-cn-local-hi", "zh-CN", true, 400),
                new VoiceOption("", "zh-CN", true, 500),
                null
        );
        List<VoiceOption> ranked = TtsVoiceFilter.rank(input);
        check(ranked.size() == 5, "dedup & drop empty/null: " + ranked.size());
        check("zh-cn-local-hi".equals(ranked.get(0).name), "first should be local zh high quality");
        check("zh-cn-local-low".equals(ranked.get(1).name), "second should be local zh lower quality");
        check("en-us-local".equals(ranked.get(2).name), "third should be local en");
        check("zh-cn-net".equals(ranked.get(3).name), "fourth should be network zh");
        check("en-us-net".equals(ranked.get(4).name), "fifth should be network en");

        check("zh-cn-local-hi".equals(TtsVoiceFilter.resolveSaved(ranked, "zh-cn-local-hi")),
                "saved existing voice kept");
        check("".equals(TtsVoiceFilter.resolveSaved(ranked, "missing-voice")),
                "missing saved voice falls back to empty default");
        check("".equals(TtsVoiceFilter.resolveSaved(Collections.<VoiceOption>emptyList(), "zh-cn-local-hi")),
                "empty list falls back to empty default");

        String label = TtsVoiceFilter.formatLabel(ranked.get(0));
        check(label.contains("zh-CN") && label.contains("离线") && label.contains("高音质")
                && label.contains("zh-cn-local-hi"), "label format: " + label);
        check("系统默认".equals(TtsVoiceFilter.formatLabel(null)), "null label");

        System.out.println("TtsVoiceFilterTest: all checks passed");
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError("TtsVoiceFilterTest failed: " + msg);
    }
}
