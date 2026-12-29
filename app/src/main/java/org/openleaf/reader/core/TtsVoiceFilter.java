package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 本地 TTS 音色筛选与展示（纯 Java，不依赖 Android 框架）。
 *
 * <p>优先把离线可用（local）与中文（zh/cmn）音色排在前面，并把底层 voice name
 * 格式化为可读标签；找不到已保存音色时安全回退到系统默认（空串）。
 */
public final class TtsVoiceFilter {
    private TtsVoiceFilter() {}

    public static final class VoiceOption {
        public final String name;
        public final String languageTag;
        public final boolean local;
        public final int quality;

        public VoiceOption(String name, String languageTag, boolean local, int quality) {
            this.name = name == null ? "" : name.trim();
            this.languageTag = languageTag == null ? "" : languageTag.trim();
            this.local = local;
            this.quality = quality;
        }
    }

    public static List<VoiceOption> rank(List<VoiceOption> raw) {
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        List<VoiceOption> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (VoiceOption v : raw) {
            if (v == null || v.name.isEmpty()) continue;
            if (seen.add(v.name)) out.add(v);
        }
        Collections.sort(out, new Comparator<VoiceOption>() {
            @Override public int compare(VoiceOption a, VoiceOption b) {
                if (a.local != b.local) return a.local ? -1 : 1;
                boolean aZh = isChinese(a.languageTag);
                boolean bZh = isChinese(b.languageTag);
                if (aZh != bZh) return aZh ? -1 : 1;
                if (a.quality != b.quality) return Integer.compare(b.quality, a.quality);
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    public static boolean isChinese(String languageTag) {
        if (languageTag == null) return false;
        String lower = languageTag.toLowerCase(Locale.ROOT);
        return lower.startsWith("zh") || lower.startsWith("cmn") || lower.startsWith("yue");
    }

    public static String formatLabel(VoiceOption option) {
        if (option == null || option.name.isEmpty()) return "系统默认";
        String lang = option.languageTag.isEmpty() ? "未知语言" : option.languageTag;
        String mode = option.local ? "离线" : "在线";
        String tier = option.quality >= 400 ? "高音质" : (option.quality >= 300 ? "标准" : "轻量");
        return lang + " · " + mode + " · " + tier + " (" + option.name + ")";
    }

    public static String resolveSaved(List<VoiceOption> ranked, String savedName) {
        if (savedName == null || savedName.trim().isEmpty() || ranked == null) return "";
        String target = savedName.trim();
        for (VoiceOption v : ranked) {
            if (v != null && target.equals(v.name)) return target;
        }
        return "";
    }
}
