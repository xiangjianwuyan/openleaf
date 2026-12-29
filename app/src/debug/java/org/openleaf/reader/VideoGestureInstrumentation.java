/**
 * 文件名：VideoGestureInstrumentation.java
 * 所属模块：Android / 视频手势验收
 * 文件职责：通过系统触摸分发核对独立播放页的点击、拖动、自动隐藏和临时倍速。
 */
package org.openleaf.reader;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import androidx.media3.common.Player;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/** 分离按钮点按与画面双击，统计真实定位事件，避免把前一帧当成提交结果。 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class VideoGestureInstrumentation extends Instrumentation {
    private VideoPlayerActivity activity;
    private final StringBuilder report = new StringBuilder();

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            exercise();
            result.putString("stream", "\nPASS video gestures\n" + report);
            finish(-1, result);
        } catch (Throwable error) {
            result.putString("stream", "\nFAIL video gestures\n" + report
                    + android.util.Log.getStackTraceString(error));
            finish(1, result);
        }
    }

    private void exercise() throws Exception {
        Context context = getTargetContext();
        require(BuildConfig.DEBUG && context.getPackageName().endsWith(".localreaderqa"),
                "requires isolated QA application");
        ReaderDeviceTestSupport.foreground(this);
        File fixture = new File(context.getExternalFilesDir(null), "qa-fixtures/video-b/wide.mp4");
        File video = File.createTempFile("video-gesture-", ".mp4", context.getCacheDir());
        try (InputStream in = fixture.isFile() ? new java.io.FileInputStream(fixture) : context.getAssets().open("synthetic-video.mp4");
             FileOutputStream out = new FileOutputStream(video)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
        }
        try {
            activity = (VideoPlayerActivity) ReaderDeviceTestSupport.start(this,
                    VideoPlayerActivity.createIntent(context, Uri.fromFile(video), "手势夹具", "QA fixture", 0L));
            await("video starts", () -> activity.hasWindowFocus() && activity.playback.player.isPlaying());
            VideoControlsView c = activity.controls;
            OpenLeafPlayer p = activity.playback.player;
            int[] box = box(c.touch);
            int min = Ui.dp(activity, 48);
            for (View v : new View[]{c.play, c.rotate, c.tracks, c.lock, c.pip, c.bar}) {
                if (v.getVisibility() != View.GONE) require(v.getWidth() >= min && v.getHeight() >= min,
                        v.getContentDescription() + " " + v.getWidth() + "x" + v.getHeight());
            }
            await("play button visible", () -> c.play.isShown() && p.isPlaying());
            verifyRapidPause(c, p);
            tap(box, .5f, .31f);
            SystemClock.sleep(70);
            tap(box, .5f, .31f);
            SystemClock.sleep(320);
            require(ui(() -> p.wantsPlayback() && c.visible()), "empty center double tap");
            runOnMainSync(p::pause);
            tap(box, .32f, .29f);
            SystemClock.sleep(60);
            tap(box, .68f, .29f);
            SystemClock.sleep(360);
            require(ui(() -> c.visible() && !p.wantsPlayback()), "distant taps merged");
            report.append("PASS empty center double tap and independent taps\n");
            verifyDrag(c.touch, .31f, p);
            verifyDrag(c.bar, .5f, p);
            if (fixture.isFile()) {
                runOnMainSync(() -> { p.seekTo(12000); p.play(); });
                await("auto hide", () -> !c.visible() && p.isPlaying());
                long now = SystemClock.uptimeMillis();
                send(box, now, MotionEvent.ACTION_DOWN, .4f, .32f);
                await("temporary speed", () -> p.underlying().getPlaybackParameters().speed == 2f);
                send(box, now, MotionEvent.ACTION_CANCEL, .4f, .32f);
                require(ui(() -> p.underlying().getPlaybackParameters().speed == 1f), "temporary speed leaked");
                report.append("PASS auto-hide, long press cancellation\n");
            }
        } finally {
            if (activity != null) runOnMainSync(activity::finish);
            video.delete();
        }
    }

    /** sendPointerSync 会等待窗口分发。固定两次抬手间隔，避免设备忙时把慢点按当双击验收。 */
    private void verifyRapidPause(VideoControlsView controls, OpenLeafPlayer player) throws Exception {
        int[] button = box(controls.play);
        AtomicInteger changes = new AtomicInteger();
        Player.Listener listener = new Player.Listener() {
            @Override public void onPlayWhenReadyChanged(boolean play, int reason) { changes.incrementAndGet(); }
        };
        runOnMainSync(() -> player.underlying().addListener(listener));
        try {
            long start = SystemClock.uptimeMillis();
            for (long up : new long[]{start - 70, start}) {
                send(button, up - 20, up - 20, MotionEvent.ACTION_DOWN, .5f, .5f);
                send(button, up - 20, up, MotionEvent.ACTION_UP, .5f, .5f);
            }
            waitForIdleSync();
            report.append("button upGap=70 deliveryMs=").append(SystemClock.uptimeMillis() - start)
                    .append(" changes=").append(changes.get()).append(" play=").append(ui(player::wantsPlayback)).append('\n');
            require(changes.get() == 1 && ui(() -> !player.wantsPlayback()
                    && "播放".contentEquals(controls.play.getContentDescription())), "two rapid button taps pause once");
            report.append("PASS hit targets, central button toggles once\n");
        } finally { runOnMainSync(() -> player.underlying().removeListener(listener)); }
    }

    private int[] box(View v) throws Exception {
        return ui(() -> {
            int[] xy = new int[2];
            v.getLocationOnScreen(xy);
            return new int[]{xy[0], xy[1], v.getWidth(), v.getHeight()};
        });
    }

    /** 分别在画面和真实时间轴注入相同按下、移动、取消或抬手；统计 Media3 实际的 seek 不连续事件。 */
    private void verifyDrag(View source, float y, OpenLeafPlayer p) throws Exception {
        int[] bounds = box(source);
        AtomicInteger count = new AtomicInteger();
        Player.Listener listener = new Player.Listener() {
            @Override public void onPositionDiscontinuity(Player.PositionInfo oldPos, Player.PositionInfo newPos, int reason) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) count.incrementAndGet();
            }
        };
        runOnMainSync(() -> { p.pause(); p.seekTo(1000); });
        await("position", () -> p.position() == 1000 && activity.playback.canSeek());
        runOnMainSync(() -> p.underlying().addListener(listener));
        try {
            for (int end : new int[]{MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP}) {
                long now = SystemClock.uptimeMillis();
                send(bounds, now, MotionEvent.ACTION_DOWN, .2f, y);
                send(bounds, now, MotionEvent.ACTION_MOVE, .71f, y);
                await("drag preview", () -> activity.controls.target() > 1000);
                long target = ui(() -> activity.controls.target());
                require(count.get() == 0 && ui(p::position) == 1000, "preview committed");
                send(bounds, now, end, .71f, y);
                await("gesture finished", () -> activity.controls.target() < 0);
                long actual = ui(p::position);
                boolean cancel = end == MotionEvent.ACTION_CANCEL;
                report.append(source.getClass().getSimpleName()).append(cancel ? " cancel" : " up")
                        .append(" target=").append(target).append(" actual=").append(actual)
                        .append(" seeks=").append(count.get()).append('\n');
                require(count.get() == (cancel ? 0 : 1) && !ui(p::wantsPlayback)
                        && Math.abs(actual - (cancel ? 1000 : target)) <= 250, "wrong delivery");
            }
        } finally { runOnMainSync(() -> p.underlying().removeListener(listener)); }
    }

    private void tap(int[] box, float x, float y) {
        long now = SystemClock.uptimeMillis();
        send(box, now, MotionEvent.ACTION_DOWN, x, y);
        send(box, now, MotionEvent.ACTION_UP, x, y);
    }

    private void send(int[] box, long start, int action, float x, float y) {
        send(box, start, SystemClock.uptimeMillis(), action, x, y);
    }

    private void send(int[] box, long start, long time, int action, float x, float y) {
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        pointer.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = box[0] + x * box[2];
        coords.y = box[1] + y * box[3];
        coords.pressure = action == MotionEvent.ACTION_UP ? 0f : 1f;
        coords.size = 1f;
        MotionEvent event = MotionEvent.obtain(start, time, action, 1,
                new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { sendPointerSync(event); } finally { event.recycle(); }
    }

    private <T> T ui(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        runOnMainSync(task);
        return task.get();
    }

    private void await(String label, Callable<Boolean> condition) throws Exception {
        long until = SystemClock.uptimeMillis() + 15_000L;
        do {
            if (ui(condition)) return;
            SystemClock.sleep(50L);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError(label);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
