package org.openleaf.reader;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/** Device replay for video double-tap and overlay hit targets. */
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
        File video = new File(context.getCacheDir(), "video-gesture-fixture.mp4");
        try (InputStream in = context.getAssets().open("synthetic-video.mp4");
             FileOutputStream out = new FileOutputStream(video)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
        }
        try {
            Intent intent = VideoPlayerActivity.createIntent(context, Uri.fromFile(video),
                    "手势夹具", "QA fixture", 0L);
            activity = (VideoPlayerActivity) ReaderDeviceTestSupport.start(this, intent);
            await("video prepared", () -> activity.hasWindowFocus()
                    && (Boolean) field("prepared") && field("player") != null
                    && ((OpenLeafPlayer) field("player")).duration() > 0L);
            await("video starts playing", () -> ((OpenLeafPlayer) field("player")).isPlaying());

            View touchLayer = (View) field("touchLayer");
            int[] box = ui(() -> {
                int[] xy = new int[2];
                touchLayer.getLocationOnScreen(xy);
                return new int[]{xy[0], xy[1], touchLayer.getWidth(), touchLayer.getHeight()};
            });
            require(box[2] > 0 && box[3] > 0, "video touch layer has no size");
            int minHit = Math.round(activity.getResources().getDisplayMetrics().density * 48f);
            for (String name : new String[]{"playPauseBtn", "speedBtn", "resizeBtn", "tracksBtn",
                    "pipBtn", "rotateBtn", "lockBtn"}) {
                View button = (View) field(name);
                require(button.getWidth() >= minHit && button.getHeight() >= minHit,
                        name + " below 48dp hit target: " + button.getWidth() + "x" + button.getHeight());
            }
            report.append("PASS video overlay controls are at least 48dp\n");
            File captures = new File(context.getExternalFilesDir(null), "a2b-video");
            require(captures.mkdirs() || captures.isDirectory(), "cannot create video screenshot directory");
            Bitmap shot = getUiAutomation().takeScreenshot();
            require(shot != null, "video screenshot unavailable");
            try (FileOutputStream out = new FileOutputStream(new File(captures, "overlay-before-double-tap.png"))) {
                require(shot.compress(Bitmap.CompressFormat.PNG, 100, out), "video screenshot encode failed");
            } finally {
                shot.recycle();
            }
            report.append("PASS video overlay screenshot at ").append(captures.getAbsolutePath()).append('\n');

            boolean beforeControls = (Boolean) field("controlsVisible");
            boolean beforePlaying = ui(() -> ((OpenLeafPlayer) field("player")).isPlaying());
            tap(box, .50f, .50f);
            SystemClock.sleep(70L);
            tap(box, .50f, .50f);
            SystemClock.sleep(350L);
            boolean afterControls = (Boolean) field("controlsVisible");
            boolean afterPlaying = ui(() -> ((OpenLeafPlayer) field("player")).isPlaying());
            require(afterControls == beforeControls,
                    "double tap changed controls visibility (single-tap flash or toggle)");
            require(afterPlaying != beforePlaying, "double tap did not toggle center playback");
            report.append("PASS center double tap toggles playback without single-tap control flash\n");
        } finally {
            if (activity != null) {
                runOnMainSync(activity::finish);
                waitForIdleSync();
                activity = null;
            }
            video.delete();
        }
    }

    private void tap(int[] box, float x, float y) {
        long now = SystemClock.uptimeMillis();
        send(box, now, MotionEvent.ACTION_DOWN, x, y);
        send(box, now, MotionEvent.ACTION_UP, x, y);
    }

    private void send(int[] box, long start, int action, float x, float y) {
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        pointer.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = box[0] + x * box[2];
        coords.y = box[1] + y * box[3];
        coords.pressure = action == MotionEvent.ACTION_UP ? 0f : 1f;
        coords.size = 1f;
        MotionEvent event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, 1,
                new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { sendPointerSync(event); } finally { event.recycle(); }
    }

    private Object field(String name) throws Exception {
        Field field = VideoPlayerActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(activity);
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
