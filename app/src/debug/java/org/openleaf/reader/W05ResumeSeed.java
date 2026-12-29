package org.openleaf.reader;

import android.app.Instrumentation;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import org.openleaf.reader.core.ReadingAnchor;
import org.openleaf.reader.core.ReadingLedger;
import org.openleaf.reader.core.MediaAttribution;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import android.content.Intent;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

public final class W05ResumeSeed extends Instrumentation {
    private boolean statsUi;
    private boolean overlap;
    private boolean zoneSwitch;
    @Override public void onCreate(Bundle options) {
        super.onCreate(options);
        statsUi = options != null && "true".equals(options.getString("statsUi"));
        overlap = options != null && "true".equals(options.getString("overlap"));
        zoneSwitch = options != null && "true".equals(options.getString("zoneSwitch"));
        start();
    }
    private String checkStatsUi(Context ctx, String bookId) {
        need(ctx.getPackageName().endsWith("w05comparenew"), "wrong fixture variant");
        ReadingStatsStore store = new ReadingStatsStore(ctx);
        LocalDate today = LocalDate.now();
        need(store.totalSeconds() == 0L, "fixture requires clean stats");
        need(store.recordWindow(UUID.randomUUID(), bookId, ReadingLedger.Kind.TEXT,
                Map.of(today, 120L), null, null) == ReadingStatsStore.WriteResult.INSERTED, "text write failed");
        String mediaKey = "w02b-fixture-audio";
        need(store.recordWindow(UUID.randomUUID(), MediaAttribution.id(ReadingLedger.Kind.AUDIO, mediaKey), ReadingLedger.Kind.AUDIO,
                Map.of(today, 180L), mediaKey, "统计测试音频") == ReadingStatsStore.WriteResult.INSERTED, "audio write failed");
        need(store.totalSeconds() == 300L && store.todaySeconds() == 300L, "fixture totals differ");
        Bundle progress = new Bundle();
        progress.putString("stream", "PASS fixture persisted: 120 + 180 = 300 seconds");
        sendStatus(0, progress);
        ActivityMonitor monitor = addMonitor(StatsActivity.class.getName(), null, false);
        StatsActivity activity;
        try {
            ctx.startActivity(new Intent(ctx, StatsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            activity = (StatsActivity) monitor.waitForActivityWithTimeout(8000);
        } finally {
            removeMonitor(monitor);
        }
        need(activity != null, "statistics activity not observed after launch");
        try {
            boolean[] verified = {false};
            for (int attempt = 0; attempt < 20 && !verified[0]; attempt++) {
                runOnMainSync(() -> {
                    View root = activity.getWindow().getDecorView();
                    if (!activity.hasWindowFocus()) return;
                    TextView title = find(root, "今日阅读与听读");
                    TextView total = find(root, "5 分钟");
                    TextView detail = find(root, "各媒介分别累计；边读边听时两项均计。  文字阅读 2 分钟  漫画阅读 0 分钟  听书/音频 3 分钟");
                    verified[0] = fullyVisible(title) && fullyVisible(total) && fullyVisible(detail);
                });
                if (!verified[0]) android.os.SystemClock.sleep(150);
            }
            need(verified[0], "expected stats title, 5 minutes and complete breakdown not fully visible");
            android.content.res.Configuration config = activity.getResources().getConfiguration();
            return "\nPASS W02b stats UI: total=5min text=2min comic=0min audio=3min; additive label fully visible; "
                    + config.screenWidthDp + "x" + config.screenHeightDp + "dp fontScale=" + config.fontScale + "\n";
        } finally {
            runOnMainSync(activity::finish);
        }
    }

    private android.app.Activity launch(Context ctx, Class<?> type, Intent intent) {
        ActivityMonitor monitor = addMonitor(type.getName(), null, false);
        try {
            runOnMainSync(() -> ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
            android.app.Activity activity = monitor.waitForActivityWithTimeout(8000);
            need(activity != null, "did not launch " + type.getSimpleName());
            return activity;
        } finally {
            removeMonitor(monitor);
        }
    }

    private String checkLiveOverlap(Context ctx, String bookId) throws Exception {
        need(ctx.getPackageName().equals("org.openleaf.reader.w05comparenew"), "wrong fixture variant");
        ReadingStatsStore store = new ReadingStatsStore(ctx);
        need(store.totalSeconds() == 0, "live overlap needs empty ledger");
        File wav = File.createTempFile("overlap-", ".wav", ctx.getFilesDir());
        AudioPlayerActivity audio = null;
        ReaderActivity reader = null;
        try {
            int samples = 16000 * 40;
            var bytes = java.nio.ByteBuffer.allocate(44 + samples * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            bytes.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + samples * 2);
            bytes.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
            bytes.putShort((short) 1).putShort((short) 1).putInt(16000).putInt(32000);
            bytes.putShort((short) 2).putShort((short) 16);
            bytes.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(samples * 2);
            for (int i = 0; i < samples; i++) bytes.putShort((short) (128 * Math.sin(i * Math.PI * 880 / 16000)));
            Files.write(wav.toPath(), bytes.array());
            var paths = new java.util.ArrayList<String>();
            paths.add(Uri.fromFile(wav).toString());
            audio = (AudioPlayerActivity) launch(ctx, AudioPlayerActivity.class,
                    new Intent(ctx, AudioPlayerActivity.class).putStringArrayListExtra(AudioPlayerActivity.EXTRA_PLAY_URIS, paths));
            var playerField = AudioPlayerActivity.class.getDeclaredField("player");
            playerField.setAccessible(true);
            var windowField = ReaderActivity.class.getDeclaredField("readingWindow");
            windowField.setAccessible(true);
            AudioPlayerActivity playing = audio;
            OpenLeafPlayer[] active = {null};
            for (int i = 0; i < 40 && active[0] == null; i++) {
                runOnMainSync(() -> {
                    OpenLeafPlayer candidate = (OpenLeafPlayer) readField(playerField, playing);
                    if (candidate != null && candidate.isPlaying() && playing.hasWindowFocus()) active[0] = candidate;
                });
                if (active[0] == null) android.os.SystemClock.sleep(100);
            }
            need(active[0] != null, "audio never became actively playing");
            reader = (ReaderActivity) launch(ctx, ReaderActivity.class, new Intent(ctx, ReaderActivity.class)
                    .putExtra("bookId", bookId).putExtra("title", "重叠统计验收书").putExtra("format", "txt"));
            ReaderActivity reading = reader;
            Object[] window = {null};
            for (int i = 0; i < 60 && window[0] == null; i++) {
                runOnMainSync(() -> {
                    if (reading.hasWindowFocus() && !playing.hasWindowFocus()) window[0] = readField(windowField, reading);
                });
                if (window[0] == null) android.os.SystemClock.sleep(100);
            }
            need(window[0] != null, "foreground TXT never opened a real reading window");
            long start = android.os.SystemClock.elapsedRealtime();
            long[] positions = { -1L, -1L };
            for (int i = 0; i <= 14; i++) {
                runOnMainSync(() -> {
                    need(reading.hasWindowFocus() && readField(windowField, reading) == window[0], "reader window changed");
                    need(!playing.hasWindowFocus() && readField(playerField, playing) == active[0] && active[0].isPlaying(),
                            "background player stopped or was replaced");
                    positions[1] = active[0].position();
                });
                if (i == 0) positions[0] = positions[1];
                if (i < 14) android.os.SystemClock.sleep(500);
            }
            long elapsed = android.os.SystemClock.elapsedRealtime() - start;
            long advanced = positions[1] - positions[0];
            need(advanced >= elapsed - 750 && advanced <= elapsed + 750, "unexpected PCM position advance: " + advanced);
            runOnMainSync(reading::finish);
            runOnMainSync(playing::finish);
            Map<ReadingLedger.Kind, Long> totals = store.totalsByKind();
            for (int i = 0; i < 40 && (totals.getOrDefault(ReadingLedger.Kind.TEXT, 0L) == 0
                    || totals.getOrDefault(ReadingLedger.Kind.AUDIO, 0L) == 0); i++) {
                android.os.SystemClock.sleep(100);
                totals = store.totalsByKind();
            }
            long text = totals.getOrDefault(ReadingLedger.Kind.TEXT, 0L);
            long listen = totals.getOrDefault(ReadingLedger.Kind.AUDIO, 0L);
            long minimum = elapsed / 1000 - 1;
            need(text >= minimum && listen >= minimum && text + listen > elapsed / 1000 + 2
                    && text + listen == store.totalSeconds(), "unexpected SQLite kind totals: " + totals);
            return "\nPASS W02b live overlap: observedMs=" + elapsed + " playbackAdvanceMs=" + advanced
                    + " textSeconds=" + text + " audioSeconds=" + listen + " totalSeconds=" + (text + listen) + "\n";
        } finally {
            if (reader != null) runOnMainSync(reader::finish);
            if (audio != null) runOnMainSync(audio::finish);
            Files.deleteIfExists(wav.toPath());
        }
    }

    private String checkZoneSwitch(Context ctx, String bookId) throws Exception {
        need(ctx.getPackageName().equals("org.openleaf.reader.w05comparenew"), "wrong fixture variant");
        var original = java.util.TimeZone.getDefault();
        var west = java.util.TimeZone.getTimeZone("GMT-12:00");
        var east = java.util.TimeZone.getTimeZone("GMT+14:00");
        var instant = java.time.Instant.now();
        var before = instant.atZone(west.toZoneId()).toLocalDate();
        var after = instant.atZone(east.toZoneId()).toLocalDate();
        need(before.isBefore(after), "timezones must put the observed instant on different days");
        ReadingStatsStore store = new ReadingStatsStore(ctx);
        need(store.totalSeconds() == 0, "zone switch needs empty ledger");
        var field = ReaderActivity.class.getDeclaredField("readingWindow");
        field.setAccessible(true);
        ReaderActivity open = null;
        try {
            runOnMainSync(() -> java.util.TimeZone.setDefault(west));
            open = openZoneReader(ctx, bookId);
            Object first = awaitZoneWindow(open, field);
            runOnMainSync(() -> java.util.TimeZone.setDefault(east));
            need(java.time.ZoneId.systemDefault().equals(east.toZoneId()), "process timezone did not change");
            android.os.SystemClock.sleep(4100);
            ReaderActivity closing = open;
            runOnMainSync(() -> {
                need(closing.hasWindowFocus() && readField(field, closing) == first, "changed zone replaced active window");
                closing.finish();
            });
            awaitLedger(store, 3);
            var firstDays = store.dailyTotals(4);
            long oldSeconds = firstDays.getOrDefault(before.toString(), 0L);
            need(oldSeconds >= 4 && oldSeconds <= 7 && oldSeconds == store.totalSeconds()
                    && store.todaySeconds() == 0, "old live window moved to wrong day: " + firstDays);
            open = openZoneReader(ctx, bookId);
            awaitZoneWindow(open, field);
            android.os.SystemClock.sleep(4100);
            runOnMainSync(open::finish);
            awaitLedger(store, oldSeconds + 3);
            var bothDays = store.dailyTotals(4);
            long newSeconds = bothDays.getOrDefault(after.toString(), 0L);
            need(newSeconds >= 4 && newSeconds <= 7 && newSeconds == store.todaySeconds()
                    && bothDays.getOrDefault(before.toString(), 0L) == oldSeconds
                    && oldSeconds + newSeconds == store.totalSeconds(), "new live window did not use new day: " + bothDays);
            return "\nPASS W02b process zone switch: oldDay=" + before + " oldSeconds=" + oldSeconds
                    + " newDay=" + after + " newSeconds=" + newSeconds + " totalSeconds=" + store.totalSeconds() + "\n";
        } finally {
            try {
                if (open != null) runOnMainSync(open::finish);
            } finally {
                runOnMainSync(() -> java.util.TimeZone.setDefault(original));
                need(java.time.ZoneId.systemDefault().equals(original.toZoneId()), "process timezone restoration failed");
            }
        }
    }

    private ReaderActivity openZoneReader(Context ctx, String bookId) {
        return (ReaderActivity) launch(ctx, ReaderActivity.class, new Intent(ctx, ReaderActivity.class)
                .putExtra("bookId", bookId).putExtra("title", "时区记账验收书").putExtra("format", "txt"));
    }

    private Object awaitZoneWindow(ReaderActivity reader, java.lang.reflect.Field field) {
        Object[] window = {null};
        for (int i = 0; i < 60 && window[0] == null; i++) {
            runOnMainSync(() -> {
                if (reader.hasWindowFocus()) window[0] = readField(field, reader);
            });
            if (window[0] == null) android.os.SystemClock.sleep(100);
        }
        need(window[0] != null, "reader did not start a visible reading window");
        return window[0];
    }

    private static void awaitLedger(ReadingStatsStore store, long minimum) {
        for (int i = 0; i < 40 && store.totalSeconds() < minimum; i++) android.os.SystemClock.sleep(100);
        need(store.totalSeconds() >= minimum, "ledger did not settle");
    }

    private static Object readField(java.lang.reflect.Field field, Object owner) {
        try {
            return field.get(owner);
        } catch (IllegalAccessException error) {
            throw new IllegalStateException(error);
        }
    }

    private static TextView find(View view, String content) {
        if (view instanceof TextView && content.contentEquals(((TextView) view).getText())) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = find(group.getChildAt(i), content);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean fullyVisible(TextView view) {
        Rect bounds = new Rect();
        if (view == null || !view.isShown() || view.getLayout() == null || !view.getGlobalVisibleRect(bounds)
                || bounds.height() != view.getHeight() || bounds.width() != view.getWidth()) return false;
        android.text.Layout layout = view.getLayout();
        int lines = layout.getLineCount();
        if (lines == 0 || layout.getLineEnd(lines - 1) != view.getText().length()) return false;
        for (int line = 0; line < lines; line++) if (layout.getEllipsisCount(line) != 0) return false;
        return true;
    }

    private static void need(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException(reason);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context ctx = getTargetContext();
            if (!ctx.getPackageName().matches("org\\.openleaf\\.reader\\.w05compare(old|new)"))
                throw new IllegalStateException("not a disposable comparison app");
            File text = File.createTempFile("resume-", ".txt", ctx.getCacheDir());
            File pack = File.createTempFile("resume-", ".olbook", ctx.getCacheDir());
            try {
                String content = "第一章 起点\n" + "起点正文只用于验证。\n".repeat(40)
                        + "\n第二章 续读验证位置\n" + "已保存位置的专用正文。\n".repeat(40)
                        + "\n第三章 结尾\n" + "结尾正文只用于验证。\n".repeat(40);
                Files.write(text.toPath(), content.getBytes(StandardCharsets.UTF_8));
                try (FileOutputStream out = new FileOutputStream(pack)) {
                    TaggedBookPackage.write(out, text, "续读对照测试书", "txt", Collections.emptyList());
                }
                BookStore.Book book = new BookStore(ctx).importTagged(Uri.fromFile(pack), null).book;
                String id = book.id;
                if (zoneSwitch) {
                    result.putString("stream", checkZoneSwitch(ctx, id));
                } else if (overlap) {
                    result.putString("stream", checkLiveOverlap(ctx, id));
                } else if (statsUi) {
                    result.putString("stream", checkStatsUi(ctx, id));
                } else {
                    boolean saved = ctx.getSharedPreferences("reader", 0).edit()
                            .putLong("opened_" + id, 1L).putInt("progress_" + id, 33)
                            .putInt("chapter_" + id, 1).putInt("offset_" + id, 0)
                            .putInt("text_layout_version_" + id, 1)
                            .putString("anchor_" + id, ReadingAnchor.text("", 1, -1, -1, 0, false, 0).serialize())
                            .commit();
                    if (!saved) throw new IllegalStateException("fixture save failed");
                    result.putString("stream", "\nPASS W05 RESUME SEED\n");
                }
            } finally {
                Files.deleteIfExists(text.toPath());
                Files.deleteIfExists(pack.toPath());
            }
            finish(-1, result);
        } catch (Exception error) {
            result.putString("stream", android.util.Log.getStackTraceString(error));
            finish(1, result);
        }
    }
}
