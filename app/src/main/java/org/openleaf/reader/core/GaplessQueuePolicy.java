package org.openleaf.reader.core;

import java.util.List;

/**
 * 纯 JVM 无缝播放队列与循环模式策略（无 Android 依赖，可独立单测）。
 *
 * <p>为 {@code OpenLeafMediaService} 与 {@code AudioPlayerActivity} 提供一致的队列导航、
 * 播放列表变更比对（避免队列未变时误重建 ExoPlayer timeline 破坏 Gapless 预缓冲）与
 * RepeatMode 映射规则。</p>
 */
public final class GaplessQueuePolicy {
    public enum RepeatMode {
        NONE,
        ONE,
        ALL
    }

    private GaplessQueuePolicy() { }

    public static int clampIndex(int index, int size) {
        if (size <= 0) return -1;
        if (index < 0) return 0;
        if (index >= size) return size - 1;
        return index;
    }

    public static RepeatMode parseRepeatMode(String raw) {
        if (raw == null || raw.isEmpty()) return RepeatMode.NONE;
        try {
            return RepeatMode.valueOf(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return RepeatMode.NONE;
        }
    }

    public static RepeatMode nextRepeatMode(RepeatMode current) {
        if (current == null || current == RepeatMode.NONE) return RepeatMode.ONE;
        if (current == RepeatMode.ONE) return RepeatMode.ALL;
        return RepeatMode.NONE;
    }

    /**
     * 计算下一首下标：
     * <ul>
     *   <li>队列为空：返回 -1。</li>
     *   <li>{@code autoAdvance == true}（自然播完）：ONE 留在当前曲目；NONE 到末尾返回 -1；ALL 末尾回绕到 0。</li>
     *   <li>{@code autoAdvance == false}（用户手动切下一首）：无论循环模式如何，均在队列内循环推进。</li>
     * </ul>
     */
    public static int nextIndex(int currentIndex, int size, RepeatMode repeat, boolean autoAdvance) {
        if (size <= 0) return -1;
        int cur = clampIndex(currentIndex, size);
        RepeatMode mode = repeat == null ? RepeatMode.NONE : repeat;
        if (autoAdvance) {
            if (mode == RepeatMode.ONE) return cur;
            if (cur + 1 < size) return cur + 1;
            return mode == RepeatMode.ALL ? 0 : -1;
        }
        return (cur + 1) % size;
    }

    /** 计算上一首下标（队列为空返回 -1，首曲回绕到末曲）。 */
    public static int prevIndex(int currentIndex, int size) {
        if (size <= 0) return -1;
        int cur = clampIndex(currentIndex, size);
        return (cur - 1 + size) % size;
    }

    /**
     * 判断是否需要重建 ExoPlayer MediaItem 列表。
     * 仅当队列长度或任一元素 URI 发生变化时返回 true，以保留 ExoPlayer 的无缝预缓冲管线。
     */
    public static boolean shouldRebuildPlaylist(List<String> currentUris, List<String> targetUris) {
        if (currentUris == targetUris) return false;
        if (currentUris == null || targetUris == null) return true;
        int n = currentUris.size();
        if (n != targetUris.size()) return true;
        for (int i = 0; i < n; i++) {
            String a = currentUris.get(i);
            String b = targetUris.get(i);
            if (a == null ? b != null : !a.equals(b)) return true;
        }
        return false;
    }
}
