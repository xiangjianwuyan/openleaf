package org.openleaf.reader.core;

/**
 * 护眼提醒的前台计时与阈值判定（纯 JVM，无 Android 依赖）。
 *
 * <p>只统计"阅读页在前台"的累计毫秒：宿主在 resume 时启动 tick，在每次 tick 与 pause 时
 * 把真实时间差交给 {@link #accumulate}；切后台、锁屏或停在非阅读页都不会产生 tick。
 * 提醒条件只由累计时长、阈值与"今天是否已提醒"三者的纯函数决定，宿主负责显示对话框，
 * 从而让阈值边界与"忽略本次"可被 JVM 单测覆盖，不依赖 UI 状态。</p>
 */
public final class EyeCareReminder {
    /** 阈值档位：关 / 30 / 45 / 60 分钟。 */
    public static final int[] THRESHOLDS = {0, 30, 45, 60};
    /** 单次累计上限：6 小时，避免系统时间跳变把状态撑爆。 */
    public static final long MAX_DELTA_MS = 6L * 60 * 60 * 1000;
    /** 前台检查间隔：30 秒；阈值以分钟计，30 秒粒度足够且不会与自动翻页共用计时器。 */
    public static final long TICK_MS = 30_000L;

    private EyeCareReminder() { }

    public static int clampThreshold(int minutes) {
        for (int value : THRESHOLDS) if (value == minutes) return value;
        return 0;
    }

    public static String label(int minutes) {
        int safe = clampThreshold(minutes);
        return safe == 0 ? "关" : safe + " 分钟";
    }

    /** 累计一段前台时长；负数与超限时间差都按 0 处理，总额封顶 MAX_DELTA_MS。 */
    public static long accumulate(long previousMs, long deltaMs) {
        long previous = Math.max(0L, previousMs);
        long delta = Math.min(MAX_DELTA_MS, Math.max(0L, deltaMs));
        return Math.min(MAX_DELTA_MS, previous + delta);
    }

    /**
     * 跨日复位：日期一致时原样返回，否则返回空串表示累计时长与提醒状态都要清零。
     * 宿主用本地日期字符串（yyyy-MM-dd），不把时区判断混进本类。
     */
    public static String normalizedDate(String stored, String today) {
        return stored != null && stored.equals(today) ? stored : "";
    }

    /** 是否该弹提醒：阈值关闭、时长未达、或今天已提醒过，都不弹。 */
    public static boolean shouldRemind(long activeMs, int thresholdMinutes, String lastDate, String today) {
        int threshold = clampThreshold(thresholdMinutes);
        if (threshold <= 0 || activeMs < threshold * 60_000L) return false;
        return lastDate == null || !lastDate.equals(today);
    }

    /** 累计分钟数的展示文案，只用于提醒正文，不参与判定。 */
    public static String minutesLabel(long activeMs) {
        return Math.max(1, (int) (Math.max(0L, activeMs) / 60_000L)) + " 分钟";
    }
}
