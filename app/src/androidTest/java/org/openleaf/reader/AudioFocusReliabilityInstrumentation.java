package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/** Exercises W04 against the production player, including the resume path without focus. */
public final class AudioFocusReliabilityInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            exercise();
            result.putInt("failed", 0);
            result.putString("stream", "\nPASS audio focus denial, transient regain, manual pause and stale gain\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putInt("failed", 1);
            result.putString("stream", "\nFAIL audio focus\n" + Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void exercise() throws Exception {
        Context context = getTargetContext();
        require(BuildConfig.DEBUG && "org.openleaf.reader.localreaderqa".equals(context.getPackageName()),
                "requires isolated QA package");
        SharedPreferences prefs = context.getSharedPreferences("audio_player", Context.MODE_PRIVATE);
        Map<String, ?> before = prefs.getAll();
        File fixture = File.createTempFile("qa-audio-focus-", ".wav", context.getFilesDir());
        AudioPlayerActivity activity = null;
        try {
            writeSilence(fixture);
            require(prefs.edit().clear().putBoolean("media_key_hint_shown", true).commit(), "prepare test preferences");
            ReaderDeviceTestSupport.foreground(this);
            ArrayList<String> paths = new ArrayList<>();
            paths.add(Uri.fromFile(fixture).toString());
            activity = (AudioPlayerActivity) ReaderDeviceTestSupport.start(this,
                    new Intent(context, AudioPlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            .putStringArrayListExtra(AudioPlayerActivity.EXTRA_PLAY_URIS, paths)
                            .putExtra(AudioPlayerActivity.EXTRA_PLAY_INDEX, 0));
            AudioPlayerActivity a = activity;
            long deadline = SystemClock.uptimeMillis() + 15000;
            while (!ui(() -> player(a) != null && player(a).isPlaying())) {
                require(SystemClock.uptimeMillis() < deadline, "silent PCM fixture did not start");
                SystemClock.sleep(50);
            }
            ui(() -> {
                OpenLeafPlayer player = player(a);
                Field manager = field("audioManager");
                AudioManager realManager = (AudioManager) manager.get(a);
                AudioManager.OnAudioFocusChangeListener first = listener(a);
                require(first != null && realManager != null, "real focus had to be granted");
                first.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
                require(!player.underlying().getPlayWhenReady() && flag(a, "pausedByFocus"), "transient focus pause");
                first.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
                require(player.underlying().getPlayWhenReady() && !flag(a, "pausedByFocus"), "transient focus gain resumes");
                first.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
                call(a, "pausePlayback");
                first.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
                require(!player.underlying().getPlayWhenReady() && !flag(a, "playRequested"), "manual pause wins over stale gain");

                // Remove the manager only while retrying. There is no held focus at this point.
                manager.set(a, null);
                try {
                    call(a, "resumePlayback");
                    require(!player.underlying().getPlayWhenReady() && !flag(a, "playRequested")
                            && listener(a) == null, "resume without a focus grant must not request playout");
                } finally { manager.set(a, realManager); }

                call(a, "resumePlayback");
                AudioManager.OnAudioFocusChangeListener second = listener(a);
                require(second != null && second != first && player.underlying().getPlayWhenReady(), "user retry obtains fresh focus");
                first.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS);
                require(player.underlying().getPlayWhenReady() && listener(a) == second, "obsolete loss cannot pause new session");
                call(a, "pausePlayback");
                return null;
            });
        } finally {
            if (activity != null) {
                AudioPlayerActivity a = activity;
                ui(() -> { a.finish(); return null; });
                waitForIdleSync();
                long deadline = SystemClock.uptimeMillis() + 5000;
                while (!ui(a::isDestroyed) && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
                require(ui(a::isDestroyed), "activity did not finish before restoring preferences");
            }
            restore(prefs, before);
            require(fixture.delete(), "remove silent WAV fixture");
        }
    }

    private <T> T ui(Callable<T> call) throws Exception {
        FutureTask<T> task = new FutureTask<>(call);
        runOnMainSync(task);
        return task.get();
    }

    private static Field field(String name) throws Exception {
        Field field = AudioPlayerActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static OpenLeafPlayer player(AudioPlayerActivity activity) throws Exception {
        return (OpenLeafPlayer) field("player").get(activity);
    }

    private static boolean flag(AudioPlayerActivity activity, String name) throws Exception {
        return field(name).getBoolean(activity);
    }

    private static AudioManager.OnAudioFocusChangeListener listener(AudioPlayerActivity activity) throws Exception {
        return (AudioManager.OnAudioFocusChangeListener) field("focusChange").get(activity);
    }

    private static void call(AudioPlayerActivity activity, String name) throws Exception {
        Method method = AudioPlayerActivity.class.getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(activity);
    }

    @SuppressWarnings("unchecked")
    private static void restore(SharedPreferences prefs, Map<String, ?> values) {
        SharedPreferences.Editor edit = prefs.edit().clear();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            String key = entry.getKey(); Object value = entry.getValue();
            if (value instanceof String) edit.putString(key, (String) value);
            else if (value instanceof Integer) edit.putInt(key, (Integer) value);
            else if (value instanceof Long) edit.putLong(key, (Long) value);
            else if (value instanceof Float) edit.putFloat(key, (Float) value);
            else if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
            else if (value instanceof Set<?>) edit.putStringSet(key, (Set<String>) value);
        }
        require(edit.commit(), "restore audio preferences");
    }

    private static void writeSilence(File fixture) throws Exception {
        int rate = 16000, bytes = rate * 2 * 30;
        ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + bytes)
                .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16)
                .putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2)
                .putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(bytes);
        try (FileOutputStream out = new FileOutputStream(fixture)) {
            out.write(header.array());
            byte[] silence = new byte[4096];
            for (int left = bytes; left > 0; left -= silence.length) out.write(silence, 0, Math.min(left, silence.length));
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
