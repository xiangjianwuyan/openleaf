package org.openleaf.reader.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 独立视频播放器断点续播与偏好持久化纯 JVM 策略（v0.72.0，无 Android 依赖）。
 *
 * <p>按稳定 SHA-256 键保存进度与播放偏好，完播（≥95% 或长视频最后 10 秒内）自动归零，
 * 超出上限时按最近更新时间做确定性 LRU 淘汰。</p>
 */
public final class VideoResumePolicy {
    private VideoResumePolicy() { }

    public static final String PREFS_NAME = "video_resume_v1";
    /** 低于 3 秒不记录断点，避免误点即写入。 */
    public static final long MIN_SAVE_POSITION_MS = 3_000L;
    /** 完播比例阈值（95%）。 */
    public static final double COMPLETION_RATIO = 0.95d;
    /** 长视频（≥60 秒）尾段完播判定窗口（最后 10 秒）。 */
    public static final long LONG_VIDEO_MIN_DURATION_MS = 60_000L;
    public static final long COMPLETION_TAIL_MS = 10_000L;
    /** 最多保留 200 条断点记录。 */
    public static final int MAX_ENTRIES = 200;

    public static final class Entry {
        public final long positionMs;
        public final long updatedAtMs;
        public final float speed;
        public final int resizeMode;

        public Entry(long positionMs, long updatedAtMs, float speed, int resizeMode) {
            this.positionMs = Math.max(0L, positionMs);
            this.updatedAtMs = Math.max(0L, updatedAtMs);
            this.speed = VideoGesturePolicy.sanitizeSpeed(speed);
            this.resizeMode = (resizeMode == VideoGesturePolicy.RESIZE_ZOOM
                    || resizeMode == VideoGesturePolicy.RESIZE_FILL)
                    ? resizeMode : VideoGesturePolicy.RESIZE_FIT;
        }
    }

    /** 生成稳定且不含原路径明文的断点存储键（24 位十六进制 SHA-256 前缀）。 */
    public static String mediaKey(String uriString) {
        if (uriString == null || uriString.trim().isEmpty()) {
            return "";
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(uriString.trim().getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(24);
            for (int i = 0; i < 12; i++) {
                sb.append(String.format(Locale.ROOT, "%02x", digest[i] & 0xff));
            }
            return "v_" + sb;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** 判定当前位置是否已视作完播。 */
    public static boolean isCompleted(long positionMs, long durationMs) {
        if (durationMs <= 0L || positionMs <= 0L) {
            return false;
        }
        if (positionMs >= durationMs) {
            return true;
        }
        double ratio = (double) positionMs / (double) durationMs;
        if (ratio >= COMPLETION_RATIO) {
            return true;
        }
        return durationMs >= LONG_VIDEO_MIN_DURATION_MS
                && (durationMs - positionMs) <= COMPLETION_TAIL_MS;
    }

    /** 计算应落盘的断点位置：完播或不足 3 秒时归零。 */
    public static long positionToPersist(long positionMs, long durationMs) {
        if (durationMs <= 0L || positionMs < MIN_SAVE_POSITION_MS) {
            return 0L;
        }
        if (isCompleted(positionMs, durationMs)) {
            return 0L;
        }
        return Math.min(positionMs, durationMs);
    }

    /** 打开视频时解析实际续播起点：已完播或非法值回到 0。 */
    public static long resolveResumePosition(long savedPositionMs, long durationMs) {
        if (durationMs <= 0L || savedPositionMs < MIN_SAVE_POSITION_MS) {
            return 0L;
        }
        if (isCompleted(savedPositionMs, durationMs)) {
            return 0L;
        }
        return Math.min(savedPositionMs, durationMs);
    }

    /** 序列化断点记录：v1|positionMs|updatedAtMs|speed|resizeMode。 */
    public static String encode(Entry entry) {
        if (entry == null) return "";
        return String.format(Locale.ROOT, "v1|%d|%d|%.2f|%d",
                entry.positionMs, entry.updatedAtMs, entry.speed, entry.resizeMode);
    }

    /** 反序列化断点记录，损坏或未知版本返回 null。 */
    public static Entry decode(String raw) {
        if (raw == null || !raw.startsWith("v1|")) {
            return null;
        }
        String[] parts = raw.split("\\|");
        if (parts.length != 5) {
            return null;
        }
        try {
            long pos = Long.parseLong(parts[1]);
            long updated = Long.parseLong(parts[2]);
            float speed = Float.parseFloat(parts[3]);
            int resize = Integer.parseInt(parts[4]);
            if (pos < 0L || updated < 0L) return null;
            return new Entry(pos, updated, speed, resize);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * 从共享偏好快照中筛出真正的视频断点。
     *
     * <p>视频断点与应用的其他偏好共用一个 {@code SharedPreferences} 文件时，
     * 淘汰逻辑只能统计合法的 {@code v_} 键。这样不会因为其他设置项数量较多而误删
     * 非视频设置，也不会把损坏记录当成可保留的断点。</p>
     */
    public static Map<String, Long> validEntryTimestamps(Map<String, ?> values) {
        Map<String, Long> timestamps = new java.util.HashMap<>();
        if (values == null || values.isEmpty()) return timestamps;
        for (Map.Entry<String, ?> item : values.entrySet()) {
            String key = item.getKey();
            if (key == null || !key.startsWith("v_") || !(item.getValue() instanceof String raw)) {
                continue;
            }
            Entry parsed = decode(raw);
            if (parsed != null) timestamps.put(key, parsed.updatedAtMs);
        }
        return timestamps;
    }

    /**
     * 超出 maxEntries 时返回应淘汰的最旧键列表（按 updatedAtMs 升序、键名字典序稳定打破平局）。
     */
    public static List<String> keysToEvict(Map<String, Long> keyToUpdatedAt, int maxEntries) {
        if (keyToUpdatedAt == null || maxEntries < 0 || keyToUpdatedAt.size() <= maxEntries) {
            return Collections.emptyList();
        }
        List<Map.Entry<String, Long>> entries = new ArrayList<>(keyToUpdatedAt.entrySet());
        entries.sort(Comparator
                .comparingLong((Map.Entry<String, Long> e) -> e.getValue() == null ? 0L : e.getValue())
                .thenComparing(Map.Entry::getKey));
        int overflow = entries.size() - maxEntries;
        List<String> evict = new ArrayList<>(overflow);
        for (int i = 0; i < overflow; i++) {
            evict.add(entries.get(i).getKey());
        }
        return evict;
    }
}
