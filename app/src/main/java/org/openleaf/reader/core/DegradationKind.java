package org.openleaf.reader.core;

/**
 * 明确的降级事件类型（纯 JVM，无 Android 依赖）。
 *
 * <p>用于把原本静默 catch 后回退为 0 或空列表的场景显式化，
 * 同时供日志记录与 UI 提示复用统一口径。</p>
 */
public enum DegradationKind {
    AUDIO_DSP("audio_dsp", "当前音频未应用音效处理（格式不支持或 EQ 未调整），按原始音质播放"),
    TEXT_ENCODING_TOLERANT("text_encoding_tolerant", "文本存在少量损坏字节，已启用容错解码"),
    READING_STATS_UNAVAILABLE("reading_stats", "阅读时长统计读取失败，当前数值可能不完整"),
    IDEAS_UNAVAILABLE("ideas", "想法与批注统计读取失败，当前数值可能不完整"),
    LIBRARY_SIZE_UNAVAILABLE("library_size", "书库体积统计读取失败，当前数值可能不完整"),
    CACHE_SIZE_UNAVAILABLE("cache_size", "缓存体积统计读取失败，当前数值可能不完整"),
    MUSIC_LIBRARY_UNAVAILABLE("music_library", "本地音乐库读取失败，曲目列表可能不完整"),
    SOURCES_UNAVAILABLE("sources", "书源或媒体来源统计读取失败，当前数值可能不完整");

    private final String code;
    private final String defaultMessage;

    DegradationKind(String code, String defaultMessage) {
        this.code = code;
        this.defaultMessage = defaultMessage;
    }

    public String code() {
        return code;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
