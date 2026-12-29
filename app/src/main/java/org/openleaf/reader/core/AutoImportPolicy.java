package org.openleaf.reader.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 前台增量刷新的纯 JVM 决策层。
 *
 * <p>只回答三件事：这次回前台要不要跑、用户设的大小阈值怎么解析、扫描到的候选哪些该登记。
 * 不碰 Android、不碰文件 IO、不碰数据库——扫描由 DirectoryScanner 做，入库由 Android 层做。
 * 这样节流/去重/边界规则可以在 core 单测里穷举，不必靠真机猜。</p>
 */
public final class AutoImportPolicy {
    private AutoImportPolicy() { }

    /** 回前台触发的最小间隔；防止频繁切应用导致每次都全盘扫描。 */
    public static final long WINDOW_MS = 5L * 60L * 1000L;

    /** 与 DirectoryScanner.formatFor 的输出同域；azw4 被扫描器显式排除。 */
    public static final Set<String> ALLOWED_FORMATS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList("txt", "epub", "pdf", "mobi", VeneraComicsFormat.BUNDLE)));

    /** 用户设置的 MB 阈值兜底与上下界，避免坏配置变成 0 或把整盘扫完。 */
    public static final long DEFAULT_MAX_MB = 512L;
    public static final long MIN_MAX_MB = 1L;
    public static final long MAX_MAX_MB = 4096L;

    /**
     * 是否该发起一次前台扫描。
     *
     * <p>{@code lastRunMs <= 0} 表示从未跑过，直接放行；系统时间回拨（now < last）时拒绝，
     * 防止把节流窗口重置成"永远该跑"而反复全盘扫描。</p>
     */
    public static boolean shouldRun(boolean enabled, long lastRunMs, long nowMs) {
        if (!enabled) return false;
        if (lastRunMs <= 0L) return true;
        if (nowMs < lastRunMs) return false;
        return nowMs - lastRunMs >= WINDOW_MS;
    }

    /** 把偏好里的 MB 文本解析成字节数；空/非法/越界都回落到合法区间。 */
    public static long maxBytes(String rawMb) {
        long parsed = DEFAULT_MAX_MB;
        if (rawMb != null && !rawMb.trim().isEmpty()) {
            try {
                parsed = Long.parseLong(rawMb.trim());
            } catch (NumberFormatException invalid) {
                parsed = DEFAULT_MAX_MB;
            }
        }
        long mb = Math.max(MIN_MAX_MB, Math.min(MAX_MAX_MB, parsed));
        return mb * 1024L * 1024L;
    }

    /** 单条候选是否够格进入自动登记：格式受支持、大小已知且未越用户阈值与格式硬上限。 */
    public static boolean eligible(String format, long size, long maxBytes, Map<String, Long> hardLimits) {
        if (format == null) return false;
        String key = format.toLowerCase(Locale.ROOT);
        if (!ALLOWED_FORMATS.contains(key)) return false;
        if (size <= 0L) return false;
        if (maxBytes > 0L && size > maxBytes) return false;
        if (hardLimits != null) {
            Long hard = hardLimits.get(key);
            if (hard != null && hard > 0L && size > hard) return false;
        }
        return true;
    }

    /** 决策层看到的候选；assetId 是 SAF document URI 字符串，与 source_uri 同域。 */
    public static final class Candidate {
        public final String assetId, name, relativePath, format;
        public final long size;

        public Candidate(String assetId, String name, String relativePath, String format, long size) {
            this.assetId = assetId == null ? "" : assetId;
            this.name = name == null ? "" : name;
            this.relativePath = relativePath == null ? "" : relativePath;
            this.format = format == null ? "" : format.toLowerCase(Locale.ROOT);
            this.size = size;
        }
    }

    /**
     * 挑出本次要登记的候选：已入库的 URI 跳过、同一次扫描内 URI 去重、格式与大小过滤，
     * 最后按相对路径排序让入库顺序稳定（归档分组建立顺序也随之可预测）。
     */
    public static List<Candidate> selectNew(List<Candidate> candidates, Set<String> existingUris,
                                            long maxBytes, Map<String, Long> hardLimits) {
        List<Candidate> out = new ArrayList<Candidate>();
        if (candidates == null || candidates.isEmpty()) return out;
        Set<String> seen = new LinkedHashSet<String>();
        for (Candidate c : candidates) {
            if (c == null || c.assetId.isEmpty()) continue;
            if (!seen.add(c.assetId)) continue;
            if (existingUris != null && existingUris.contains(c.assetId)) continue;
            if (!eligible(c.format, c.size, maxBytes, hardLimits)) continue;
            out.add(c);
        }
        Collections.sort(out, new java.util.Comparator<Candidate>() {
            @Override public int compare(Candidate a, Candidate b) {
                return a.relativePath.compareTo(b.relativePath);
            }
        });
        return out;
    }
}
