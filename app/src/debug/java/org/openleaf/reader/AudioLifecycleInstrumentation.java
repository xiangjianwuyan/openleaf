package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.FileDataSource;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.common.audio.AudioProcessor;

import org.openleaf.reader.core.AudioEq;
import org.openleaf.reader.core.Lyrics;
import org.openleaf.reader.core.MediaAttribution;
import org.openleaf.reader.core.ReadingLedger;
import org.openleaf.reader.core.SpeechText;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;

/** Debug-only real-player lifecycle regression suite; register only in the isolated QA manifest. */
@android.annotation.TargetApi(29) // exercise() explicitly requires API 29+ before running this suite.
public final class AudioLifecycleInstrumentation extends Instrumentation {
    private static final String QA_PACKAGE = "org.openleaf.reader.localreaderqa";
    private static final long TIMEOUT_MS = 20_000L;
    private final StringBuilder report = new StringBuilder();
    private AudioPlayerActivity activity;
    private Activity cover;
    private SQLiteDatabase db;
    private String firstId, secondId;

    private boolean globalMediaKeys;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        globalMediaKeys = args != null && "true".equals(args.getString("globalMediaKeys"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            exercise();
            result.putString("stream", "\nPASS audio lifecycle\n" + report);
            finish(-1, result);
        } catch (Throwable error) {
            result.putString("stream", "\nFAIL audio lifecycle\n" + report + Log.getStackTraceString(error));
            finish(1, result);
        }
    }

    private void exercise() throws Exception {
        Context context = getTargetContext();
        require(BuildConfig.DEBUG && QA_PACKAGE.equals(context.getPackageName()),
                "requires exact isolated debug QA package " + QA_PACKAGE);
        require(Build.VERSION.SDK_INT >= 29, "requires API 29+ Handler.hasCallbacks");
        SharedPreferences prefs = context.getSharedPreferences("audio_player", Context.MODE_PRIVATE);
        Map<String, ?> original = copyPreferences(prefs);
        String token = UUID.randomUUID().toString();
        File first = new File(context.getFilesDir(), "audio-lifecycle-" + token + "-a.wav");
        File second = new File(context.getFilesDir(), "audio-lifecycle-" + token + "-b.wav");
        String firstPath = Uri.fromFile(first).toString();
        String secondPath = Uri.fromFile(second).toString();
        firstId = mediaId(firstPath);
        secondId = mediaId(secondPath);
        Throwable failure = null;
        try {
            writeTone(first, 440);
            writeTone(second, 880);
            exercisePcmChain();
            db = LibraryDatabase.get(context).getWritableDatabase();
            require(mediaSeconds(firstId) == 0 && mediaSeconds(secondId) == 0, "new fixture keys must be unused");
            String readingBefore = readingSnapshot();
            require(prefs.edit().clear().putBoolean("spectrum_enabled", true)
                    .putBoolean("media_key_hint_shown", true).putFloat("playback_speed", 1f).commit(),
                    "could not prepare isolated audio preferences");
            ReaderDeviceTestSupport.foreground(this);
            ArrayList<String> paths = new ArrayList<>();
            paths.add(firstPath);
            paths.add(secondPath);
            activity = (AudioPlayerActivity) ReaderDeviceTestSupport.start(this,
                    new Intent(context, AudioPlayerActivity.class)
                            .putStringArrayListExtra(AudioPlayerActivity.EXTRA_PLAY_URIS, paths)
                            .putExtra(AudioPlayerActivity.EXTRA_PLAY_INDEX, 0));
            await("foreground actual PCM playback", () -> flag("pageVisible") && activity.hasWindowFocus()
                    && player() != null && player().isPlaying() && player().duration() >= 89_000
                    && ((SeekBar) field("seekBar")).isEnabled());
            OpenLeafPlayer initial = ui(this::player);
            AudioProcessorChain chain = ui(() -> player().audioChain());
            require(chain != null, "spectrum-enabled playback must install the real processor chain");
            await("real decoded frames and spectrum publication", () -> chain.processedFrames() > 0
                    && chain.sampledSpectrumFrames() > 0 && number("uiTickCount") >= 3);
            require(ui(() -> ((SeekBar) field("seekBar")).getProgress() > 0), "visible progress did not advance");
            long visibleTicks = ui(() -> number("uiTickCount"));
            SystemClock.sleep(650);
            require(ui(() -> number("uiTickCount")) > visibleTicks, "visible UI ticker did not run");
            capture(context, token);
            exerciseWordLevelLyrics();
            report.append("PASS real 90s WAV, foreground progress/ticks, decoded spectrum; frames=")
                    .append(chain.processedFrames()).append('\n');

            hide();
            long[] hiddenStart = ui(() -> new long[]{number("uiTickCount"), player().position(),
                    chain.sampledSpectrumFrames(), listeningMillis(), SystemClock.elapsedRealtime()});
            SystemClock.sleep(1800);
            long[] hiddenEnd = ui(() -> new long[]{number("uiTickCount"), player().position(),
                    chain.sampledSpectrumFrames(), listeningMillis(), SystemClock.elapsedRealtime()});
            require(ui(() -> player() == initial && player().isPlaying()), "hidden page replaced or paused player");
            require(hiddenEnd[1] - hiddenStart[1] >= 1000, "background playback position did not advance");
            require(hiddenEnd[0] == hiddenStart[0], "hidden UI ticker continued");
            require(hiddenEnd[2] == hiddenStart[2], "hidden spectrum sampling continued");
            assertNoUiTicker();
            assertZero(chain.drainSpectrum(), "hidden spectrum");
            long elapsed = hiddenEnd[4] - hiddenStart[4];
            long listened = hiddenEnd[3] - hiddenStart[3];
            require(listened >= elapsed - 250 && listened <= elapsed + 250,
                    "real background listening mismatch elapsed=" + elapsed + " listening=" + listened);
            report.append("PASS hidden retains player/advancing position, zero UI callbacks/spectrum; real elapsed=")
                    .append(elapsed).append("ms listening=").append(listened).append("ms\n");
            show();
            await("fresh return spectrum and progress", () -> chain.sampledSpectrumFrames() > hiddenEnd[2]
                    && number("uiTickCount") > hiddenEnd[0]
                    && Math.abs(((SeekBar) field("seekBar")).getProgress() - player().position()) < 600);

            await("playing seek invalidates a nonempty old spectrum", () -> {
                if (!nonzero(chain.drainSpectrum())) return false;
                player().seekTo(10_000);
                assertZero(chain.drainSpectrum(), "playing seek retained old spectrum");
                return true;
            });
            await("fresh PCM after playing seek", () -> player().isPlaying()
                    && player().position() >= 10_000 && nonzero(chain.drainSpectrum()));
            ui(() -> { player().pause(); return null; }); // External underlying-player pause exercises the isPlaying callback.
            await("external pause stops activity loops", () -> !player().isPlaying() && !flag("tickerScheduled")
                    && !flag("lyricWordTickerScheduled")
                    && !handler().hasCallbacks((Runnable) field("lyricWordTicker"))
                    && number("audioStatsMark") == -1L);
            long[] pauseStart = ui(() -> new long[]{number("uiTickCount"), chain.sampledSpectrumFrames(), listeningMillis()});
            SystemClock.sleep(1800);
            long[] pauseEnd = ui(() -> new long[]{number("uiTickCount"), chain.sampledSpectrumFrames(), listeningMillis()});
            require(pauseStart[0] == pauseEnd[0], "paused UI ticker continued");
            require(pauseStart[1] == pauseEnd[1], "paused spectrum sampling continued");
            require(pauseStart[2] == pauseEnd[2], "paused wait counted as listening time");
            assertNoUiTicker();
            assertZero(chain.drainSpectrum(), "paused spectrum");
            report.append("PASS player.pause callback stops UI/sampling and excludes real 1800ms paused wait; listening=")
                    .append(pauseEnd[2]).append("ms\n");

            // While paused there can be no fresh PCM: the actual seek must invalidate any old spectrum.
            ui(() -> { player().seekTo(20_000); return null; });
            await("actual seek position", () -> Math.abs(player().position() - 20_000) < 500);
            assertZero(chain.drainSpectrum(), "seek must not retain old levels");
            ui(() -> { invoke("resumePlayback", new Class<?>[0]); return null; });
            await("resume actual playback and new spectrum", () -> player().isPlaying()
                    && currentFocus() != null && chain.sampledSpectrumFrames() > pauseEnd[1]);
            for (int i = 0; i < 3; i++) {
                hide();
                long ticks = ui(() -> number("uiTickCount"));
                SystemClock.sleep(350);
                require(ui(() -> number("uiTickCount")) == ticks, "repeated stop leaked ticker");
                assertNoUiTicker();
                show();
                long[] cadence = ui(() -> new long[]{number("uiTickCount"), SystemClock.elapsedRealtime()});
                SystemClock.sleep(750);
                long[] after = ui(() -> new long[]{number("uiTickCount"), SystemClock.elapsedRealtime()});
                long delta = after[0] - cadence[0];
                require(delta >= 2 && delta <= (after[1] - cadence[1]) / 100 + 2,
                        "duplicate/missing UI callbacks after start/stop: ticks=" + delta);
                require(ui(() -> player() == initial), "activity transition recreated player");
            }
            report.append("PASS seek invalidation; three real stop/start cycles preserve player and single-ticker cadence\n");

            // Accelerate only the accounting mark; the independent elapsed-time check above is unmodified.
            long oldBefore = mediaSeconds(firstId);
            long pending = ui(this::pendingAudioMillis);
            ui(() -> {
                injectStatsWindow(361_234L, "2026-01-01T12:00:00Z");
                invoke("switchTrack", new Class<?>[]{int.class}, 1);
                return null;
            });
            await("second fixture actual playback", () -> player() != null && player() != initial
                    && player().isPlaying() && secondPath.equals(field("audioStatsPath")));
            long oldAdded = mediaSeconds(firstId) - oldBefore;
            long expected = (pending + 361_234L) / 1000L;
            require(oldAdded >= expected && oldAdded <= expected + 1,
                    "old path attribution/capped flush lost time: expected=" + expected + " actual=" + oldAdded);
            require(mediaSeconds(secondId) == 0, "old track duration attributed to new track");
            require(readingBefore.equals(readingSnapshot()), "audio wrote reading_time");
            long oldStable = mediaSeconds(firstId);
            SystemClock.sleep(3500);
            ui(() -> { player().pause(); return null; });
            await("second fixture pause accounting", () -> number("audioStatsMark") == -1L);
            require(mediaSeconds(secondId) >= 3, "second fixture listening not persisted under its own key");
            require(mediaSeconds(firstId) == oldStable, "second fixture changed old track total");
            require(readingBefore.equals(readingSnapshot()), "audio duration leaked into reading_time");
            report.append("PASS stable old/new media_time attribution, no reading_time writes; injected mark=361234ms, old added=")
                    .append(oldAdded).append("s, new real listening=").append(mediaSeconds(secondId)).append("s\n");
            exerciseSleep();
            exercisePrepareCancellation();
            exerciseSystemFocusCompetition(context);
            exerciseFrameworkMediaKeys();
            if (globalMediaKeys) exerciseGlobalMediaKeys();
            exerciseSameUriStats();
            require(readingBefore.equals(readingSnapshot()), "extended audio probes wrote reading_time");
        } catch (Throwable error) {
            failure = error;
            throw error;
        } finally {
            try {
                closeOwnedActivities();
                if (db != null) cleanOwnRecords();
                restorePreferences(prefs, original);
                require(copyPreferences(prefs).equals(original), "audio_player preferences were not restored exactly");
                require(!first.exists() || first.delete(), "could not remove owned first WAV");
                require(!second.exists() || second.delete(), "could not remove owned second WAV");
                report.append("PASS cleanup: owned activities/files/DB keys removed; exact audio_player preferences restored\n");
            } catch (Throwable cleanup) {
                if (failure != null) failure.addSuppressed(cleanup); else throw cleanup;
            }
        }
    }

    private void exerciseSleep() throws Exception {
        hide();
        ui(() -> {
            invoke("setSleep", new Class<?>[]{int.class}, 1);
            return null;
        });
        require(ui(() -> handler().hasCallbacks((Runnable) field("sleepTicker"))), "paused/hidden sleep ticker not scheduled");
        ui(() -> { expireSleep(); return null; });
        assertSleepStopped("paused hidden expiry");
        show();
        ui(() -> { invoke("cancelSleep", new Class<?>[0]); invoke("resumePlayback", new Class<?>[0]); return null; });
        await("play before transient focus test", () -> player().isPlaying());
        ui(() -> {
            AudioManager.OnAudioFocusChangeListener focus = currentFocus();
            require(focus != null, "playing track must hold a focus listener");
            focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
            require(flag("pausedByFocus"), "focus loss did not establish resumable pause");
            invoke("setSleep", new Class<?>[]{int.class}, 1);
            expireSleep();
            focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
            return null;
        });
        assertSleepStopped("focus gain after sleep");
        // New local prepare is asynchronous. Expire in the same main-thread turn, before READY callback.
        ui(() -> {
            invoke("cancelSleep", new Class<?>[0]);
            invoke("playCurrent", new Class<?>[0]);
            require(player().underlying().getPlaybackState() != Player.STATE_READY,
                    "prepare probe must expire before first READY");
            require(flag("playRequested") && currentFocus() == null && !player().underlying().getPlayWhenReady(),
                    "prepare should record intent without taking focus or requesting playout");
            invoke("setSleep", new Class<?>[]{int.class}, 1);
            expireSleep();
            require(!flag("playRequested") && !player().underlying().getPlayWhenReady(),
                    "sleep did not cancel pending playback intent");
            return null;
        });
        await("local prepare completes after sleep", () -> player().underlying().getPlaybackState() == Player.STATE_READY);
        SystemClock.sleep(500);
        assertSleepStopped("first READY after buffering sleep");
        report.append("PASS actual sleepTicker MINUTES expiry while paused/hidden, stale focus GAIN suppression, pending playback intent cancellation and later READY suppression; deadlines accelerated\n");
    }

    /** Verify real TextView spans, the immersive-stage update, and high-frequency callback lifecycle. */
    private void exerciseWordLevelLyrics() throws Exception {
        String source = "[00:00.00]<00:00.20>你<00:00.40>好\n";
        Lyrics.Doc doc = Lyrics.parse(source.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        require(doc != null && doc.lines.size() == 1 && doc.lines.get(0).wordTimings.size() == 2,
                "enhanced LRC fixture did not produce two word timings");
        ui(() -> {
            invoke("setLyrics", new Class<?>[]{List.class}, doc.lines);
            player().seekTo(250);
            invoke("updateLyrics", new Class<?>[]{long.class}, 250L);
            return null;
        });
        await("compact lyric highlights first word", () -> hasHighlight(
                (TextView) field("lyricView"), 0, 1));
        require(ui(() -> flag("lyricWordTickerScheduled")
                        && handler().hasCallbacks((Runnable) field("lyricWordTicker"))),
                "word ticker was not scheduled during timed playback");

        long started = SystemClock.uptimeMillis();
        ui(() -> { setField("lyricOffsetMs", 200L); return null; });
        await("word ticker advances compact highlight", () -> hasHighlight(
                (TextView) field("lyricView"), 1, 2));
        long elapsed = SystemClock.uptimeMillis() - started;
        require(elapsed < 700L, "word highlight did not update on its 50ms ticker; elapsed=" + elapsed + "ms");

        ui(() -> { invoke("toggleImmersiveLyrics", new Class<?>[0]); return null; });
        await("immersive lyric highlights active word", () -> {
            @SuppressWarnings("unchecked")
            List<TextView> views = (List<TextView>) field("fullLyricsTextViews");
            return !views.isEmpty() && hasHighlight(views.get(0), 1, 2);
        });
        hide();
        show();
        await("word ticker resumes with visible playback", () -> flag("lyricWordTickerScheduled")
                && handler().hasCallbacks((Runnable) field("lyricWordTicker")));
        ui(() -> {
            invoke("toggleImmersiveLyrics", new Class<?>[0]);
            setField("lyricOffsetMs", 0L);
            return null;
        });
        report.append("PASS enhanced-LRC TextView span, 50ms word advance, immersive highlight, and stop/start ticker lifecycle\n");
    }

    /** A real file loader is held before any bytes arrive, so controller dispatch cannot race first READY. */
    private void exercisePrepareCancellation() throws Exception {
        String[] modes = {"media", "manual", "noisy"};
        for (String mode : modes) {
            GateSource gate = new GateSource();
            AtomicInteger unexpectedPlaying = new AtomicInteger();
            try {
                ui(() -> {
                    invoke("cancelSleep", new Class<?>[0]);
                    invoke("playCurrent", new Class<?>[0]);
                    require(player().underlying().getPlaybackState() != Player.STATE_READY,
                            mode + " must start before first READY");
                    player().underlying().setMediaSource(new ProgressiveMediaSource.Factory(() -> gate)
                            .createMediaSource(MediaItem.fromUri((String) field("audioStatsPath"))));
                    player().underlying().addListener(new Player.Listener() {
                        @Override public void onIsPlayingChanged(boolean playing) {
                            if (playing) unexpectedPlaying.incrementAndGet();
                        }
                    });
                    player().underlying().prepare();
                    require(player().underlying().getPlaybackState() == Player.STATE_BUFFERING
                            && flag("preparing") && flag("playRequested") && currentFocus() == null
                            && !player().underlying().getPlayWhenReady(), mode + " must buffer with intent, but without focus or playout");
                    if (mode.equals("media")) requestMediaPause(); // Actual framework dispatch is asynchronous.
                    else if (mode.equals("manual")) invoke("pausePlayback", new Class<?>[0]);
                    else ((BroadcastReceiver) field("noisy")).onReceive(activity,
                            new Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
                    if (!mode.equals("media")) require(!flag("playRequested"),
                            mode + " did not cancel pending intent in prepare turn");
                    return null;
                });
                require(gate.opened.await(TIMEOUT_MS, TimeUnit.MILLISECONDS), mode + " file loader did not reach gate");
                await(mode + " cancellation before bytes/READY", () -> player().underlying().getPlaybackState() == Player.STATE_BUFFERING
                        && !player().underlying().getPlayWhenReady()
                        && currentFocus() == null && !flag("playRequested") && !flag("pausedByFocus"));
                gate.release.countDown();
                await(mode + " actual first READY", () -> player().underlying().getPlaybackState() == Player.STATE_READY);
                long[] paused = ui(() -> new long[]{number("uiTickCount"), player().audioChain().sampledSpectrumFrames()});
                SystemClock.sleep(450);
                require(ui(() -> !player().isPlaying() && !player().underlying().getPlayWhenReady()
                        && number("uiTickCount") == paused[0]
                        && player().audioChain().sampledSpectrumFrames() == paused[1]), mode + " resumed at first READY");
                require(unexpectedPlaying.get() == 0, mode + " briefly played after cancellation");
                assertNoUiTicker();
                assertZero(ui(() -> player().audioChain().drainSpectrum()), mode + " READY spectrum");
                require(ui(() -> currentFocus() == null && !flag("playRequested") && !flag("pausedByFocus")),
                        mode + " revived cancelled intent or obtained focus at READY");
                report.append("PASS gated actual BUFFERING/first READY: ").append(mode)
                        .append("; media=framework MediaController.pause, noisy=receiver callback; no premature playing\n");
            } finally { gate.release.countDown(); }
        }
        exerciseFocusAfterReady();
    }

    private void exerciseFocusAfterReady() throws Exception {
        ui(() -> { invoke("resumePlayback", new Class<?>[0]); return null; });
        await("playback with actual focus grant", () -> player().isPlaying() && currentFocus() != null);
        AudioManager.OnAudioFocusChangeListener first = ui(this::currentFocus);
        ui(() -> {
            first.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
            require(flag("playRequested") && flag("pausedByFocus") && !player().underlying().getPlayWhenReady(),
                    "transient loss must pause while preserving intent");
            first.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
            return null;
        });
        await("valid focus GAIN resumes", () -> player().isPlaying() && !flag("pausedByFocus"));
        ui(() -> {
            first.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
            require(flag("pausedByFocus"), "second transient loss must be delivered before media pause");
            requestMediaPause();
            return null;
        });
        await("media pause abandons transiently lost focus", () -> currentFocus() == null
                && !flag("playRequested") && !flag("pausedByFocus") && !player().underlying().getPlayWhenReady());
        ui(() -> {
            first.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
            require(!player().underlying().getPlayWhenReady() && !flag("playRequested"),
                    "stale GAIN must not revive media-paused intent");
            invoke("resumePlayback", new Class<?>[0]);
            return null;
        });
        await("explicit resume with fresh focus grant", () -> player().isPlaying() && currentFocus() != null);
        ui(() -> {
            AudioManager.OnAudioFocusChangeListener second = currentFocus();
            require(second != first, "explicit resume must use a fresh listener");
            first.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS);
            require(currentFocus() == second && player().underlying().getPlayWhenReady(),
                    "old LOSS must not interrupt freshly granted playback");
            second.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS);
            require(currentFocus() == null && !flag("playRequested") && !flag("pausedByFocus")
                    && !player().underlying().getPlayWhenReady(), "permanent loss must clear intent and abandon focus");
            second.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
            require(!player().underlying().getPlayWhenReady() && !flag("playRequested"),
                    "stale GAIN after permanent loss must not resume");
            return null;
        });
        report.append("PASS actual focus grants with injected loss/gain callbacks: transient recovery, media pause, stale callback isolation, permanent loss\n");
    }

    /** Separate focus client under the QA UID; AudioService delivers all loss/gain callbacks. */
    private void exerciseSystemFocusCompetition(Context context) throws Exception {
        AudioManager manager = context.getSystemService(AudioManager.class);
        var request = new android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA).build())
                .setOnAudioFocusChangeListener(change -> {}, new Handler(context.getMainLooper()))
                .build();
        ui(() -> { invoke("resumePlayback", new Class<?>[0]); return null; });
        await("player acquired system focus before competitor", () -> activity.hasWindowFocus()
                && player().isPlaying() && currentFocus() != null);
        OpenLeafPlayer original = ui(this::player);
        for (boolean manualPause : new boolean[]{false, true}) {
            int grant = ui(() -> manager.requestAudioFocus(request));
            try {
                require(grant == AudioManager.AUDIOFOCUS_REQUEST_GRANTED, "system denied QA competitor: " + grant);
                await("system transient loss paused player", () -> player() == original && !player().isPlaying()
                        && flag("pausedByFocus") && flag("playRequested"));
                if (manualPause) {
                    ui(() -> { requestMediaPause(); return null; });
                    await("media pause removed playback intention under real focus loss", () -> currentFocus() == null
                            && !flag("playRequested") && !flag("pausedByFocus"));
                }
            } finally { ui(() -> manager.abandonAudioFocusRequest(request)); }
            if (!manualPause) {
                await("system gain restored same player", () -> player() == original && player().isPlaying()
                        && !flag("pausedByFocus"));
            } else {
                SystemClock.sleep(750);
                require(ui(() -> player() == original && !player().underlying().getPlayWhenReady()
                        && !flag("playRequested")), "system focus release revived a user-paused player");
            }
        }
        report.append("PASS AudioService transient loss/gain with a separate QA focus client; MediaController pause prevents resume\n");
    }

    private void exerciseFrameworkMediaKeys() throws Exception {
        ui(() -> { invoke("resumePlayback", new Class<?>[0]); return null; });
        await("playing before media key dispatch", () -> player().isPlaying() && currentFocus() != null);
        OpenLeafPlayer original = ui(this::player);
        dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);
        await("media pause key clears playback intent", () -> player() == original && !player().isPlaying()
                && !flag("playRequested") && currentFocus() == null);
        dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY);
        await("media play key reacquires focus on same player", () -> player() == original && player().isPlaying()
                && flag("playRequested") && currentFocus() != null);
        dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        await("toggle key leaves same player paused", () -> player() == original && !player().isPlaying()
                && !flag("playRequested") && currentFocus() == null);
        dispatchMediaKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 1);
        dispatchMediaKeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0);
        long quietUntil = SystemClock.elapsedRealtime() + 700;
        while (SystemClock.elapsedRealtime() < quietUntil) {
            require(ui(() -> player() == original && !player().isPlaying()
                    && !flag("playRequested") && currentFocus() == null), "repeat or release toggled playback");
            SystemClock.sleep(25);
        }
        report.append("PASS repeat and release do not toggle or reacquire focus\n");
        dispatchMediaKey(android.view.KeyEvent.KEYCODE_HEADSETHOOK);
        await("headset-hook key code resumes same player", () -> player() == original && player().isPlaying()
                && flag("playRequested") && currentFocus() != null);
        dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);
        await("final media pause clears playback intent", () -> !flag("playRequested") && currentFocus() == null);
        report.append("PASS framework MediaController media-key dispatch: play, pause, toggle and headset-hook key codes\\n");
    }

    private void exerciseGlobalMediaKeys() throws Exception {
        ui(() -> { invoke("resumePlayback", new Class<?>[0]); return null; });
        await("playing before global media dispatch", () -> player().isPlaying() && currentFocus() != null);
        OpenLeafPlayer original = ui(this::player);
        globalKey("pause");
        await("global pause clears playback intent", () -> player() == original && !player().isPlaying()
                && !flag("playRequested") && currentFocus() == null);
        globalKey("play");
        await("global play resumes same player", () -> player() == original && player().isPlaying()
                && flag("playRequested") && currentFocus() != null);
        globalKey("pause");
        await("global final pause", () -> player() == original && !player().isPlaying()
                && !flag("playRequested") && currentFocus() == null);
        report.append("PASS Android global media routing: pause/play/pause on isolated QA session\n");
    }

    private void globalKey(String key) throws Exception {
        // Stop rather than dispatching if the OS does not select the isolated QA session.
        String target = "(no media button target reported)";
        for (String line : shell("dumpsys media_session").split("\n")) {
            if (line.trim().startsWith("Media button session is ")) { target = line.trim(); break; }
        }
        require(target.startsWith("Media button session is " + QA_PACKAGE + "/"),
                "global key " + key + " not sent: " + target);
        String result = shell("cmd media_session dispatch " + key);
        require(result.trim().isEmpty(), "unexpected global media dispatch output: " + result.trim());
    }

    private String shell(String command) throws java.io.IOException {
        try (var input = new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                getUiAutomation().executeShellCommand(command));
             var output = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[1024];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return output.toString("UTF-8");
        }
    }

    private void dispatchMediaKeyEvent(int action, int keyCode, int repeat) throws Exception {
        ui(() -> {
            var session = (android.media.session.MediaSession) field("mediaSession");
            require(session != null && session.isActive(), "active session required for repeat/release");
            long now = SystemClock.uptimeMillis();
            require(session.getController().dispatchMediaButtonEvent(new android.view.KeyEvent(
                    now, now, action, keyCode, repeat)), "framework refused key action " + action);
            return null;
        });
    }

    private void dispatchMediaKey(int keyCode) throws Exception {
        ui(() -> {
            var session = (android.media.session.MediaSession) field("mediaSession");
            require(session != null && session.isActive(), "active MediaSession required for key dispatch");
            var controller = session.getController();
            long now = SystemClock.uptimeMillis();
            require(controller.dispatchMediaButtonEvent(new android.view.KeyEvent(now, now,
                    android.view.KeyEvent.ACTION_DOWN, keyCode, 0)), "framework refused media key down " + keyCode);
            require(controller.dispatchMediaButtonEvent(new android.view.KeyEvent(now, SystemClock.uptimeMillis(),
                    android.view.KeyEvent.ACTION_UP, keyCode, 0)), "framework refused media key up " + keyCode);
            return null;
        });
    }

    private void requestMediaPause() throws Exception {
        android.media.session.MediaSession session = (android.media.session.MediaSession) field("mediaSession");
        require(session != null && session.isActive(), "actual MediaSession unavailable");
        session.getController().getTransportControls().pause();
    }

    private AudioManager.OnAudioFocusChangeListener currentFocus() throws Exception {
        return (AudioManager.OnAudioFocusChangeListener) field("focusChange");
    }

    /** Injects accounting marks only; actual elapsed listening remains independently covered above. */
    private void exerciseSameUriStats() throws Exception {
        String id = ui(() -> mediaId((String) field("audioStatsPath")));
        long[] before = sessionTotals(id);
        long mediaBefore = mediaSeconds(id);
        for (int round = 0; round < 3; round++) {
            ui(() -> {
                invoke("playCurrent", new Class<?>[0]);
                return null;
            });
            await("same URI actual ready/playing round " + round, () -> player().isPlaying()
                    && player().underlying().getPlaybackState() == Player.STATE_READY);
            // Event identifiers are opaque. The persisted row count and totals detect reuse,
            // without relying on identifier ordering or replacing the production identifier.
            boolean crossing = round == 0;
            ui(() -> {
                setField("audioStatsBuffer", new org.openleaf.reader.core.PlaybackDayBuffer());
                injectStatsWindow(3_234L, crossing ? "2026-01-01T23:59:59Z" : "2026-01-02T12:00:00Z");
                invoke("pausePlayback", new Class<?>[0]);
                require(number("audioStatsMark") == -1L, "same URI pause did not flush");
                return null;
            });
            long[] totals = sessionTotals(id);
            long expected = (round + 1L) * 3L;
            require(mediaSeconds(id) - mediaBefore == expected, "same URI media_time deduplicated real segment round=" + round);
            require(totals[0] - before[0] == round + 2L && totals[1] - before[1] == expected,
                    "same URI reading_sessions count/sum diverged round=" + round);
        }
        require(mediaSecondsOnDay(id, "2026-01-01") == 1 && mediaSecondsOnDay(id, "2026-01-02") == 8,
                "cross-midnight audio attribution must be 1s + 2s before subsequent windows");
        report.append("PASS same URI rebuilds + actual DB: +9s/+4 events; UTC midnight split 1s+2s\n");
    }

    private long mediaSecondsOnDay(String id, String day) {
        try (Cursor cursor = db.rawQuery("SELECT seconds FROM media_time WHERE source_id=? AND day=?", new String[]{id, day})) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0L;
        }
    }

    private long pendingAudioMillis() throws Exception {
        return ((org.openleaf.reader.core.PlaybackDayBuffer) field("audioStatsBuffer")).pendingMillis();
    }

    private void injectStatsWindow(long millis, String wall) throws Exception {
        long start = SystemClock.elapsedRealtime() - millis;
        setField("audioStatsMark", start);
        setField("audioStatsWindow", new org.openleaf.reader.core.ReadingTimeWindow(start,
                java.time.Instant.parse(wall).toEpochMilli(), java.time.ZoneOffset.UTC));
    }

    private long[] sessionTotals(String id) {
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*),COALESCE(SUM(seconds),0) FROM reading_sessions WHERE book_id=?",
                new String[]{id})) {
            require(cursor.moveToFirst(), "missing reading_sessions aggregate");
            return new long[]{cursor.getLong(0), cursor.getLong(1)};
        }
    }

    private static final class GateSource implements DataSource {
        final CountDownLatch opened = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        private final FileDataSource file = new FileDataSource();
        @Override public void addTransferListener(TransferListener listener) { file.addTransferListener(listener); }
        @Override public long open(DataSpec spec) throws IOException {
            opened.countDown();
            try {
                if (!release.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)) throw new IOException("QA WAV gate timed out");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("QA WAV gate interrupted");
            }
            return file.open(spec);
        }
        @Override public int read(byte[] buffer, int offset, int length) throws IOException { return file.read(buffer, offset, length); }
        @Override public Uri getUri() { return file.getUri(); }
        @Override public void close() throws IOException { file.close(); }
    }

    private void expireSleep() throws Exception {
        SpeechText.SleepTimer timer = (SpeechText.SleepTimer) field("sleepTimer");
        require(timer.kind() == SpeechText.SleepTimer.Kind.MINUTES, "setSleep did not set MINUTES");
        timer.setMinutes(SystemClock.elapsedRealtime() - 60_001L, 1);
        ((Runnable) field("sleepTicker")).run();
    }

    private void assertSleepStopped(String label) throws Exception {
        require(ui(() -> flag("sleepFired") && !flag("pausedByFocus") && !player().isPlaying()
                && !player().underlying().getPlayWhenReady()
                && ((SpeechText.SleepTimer) field("sleepTimer")).kind() == SpeechText.SleepTimer.Kind.OFF
                && !handler().hasCallbacks((Runnable) field("sleepTicker"))), label + " resumed playback or retained sleep callback");
        assertNoUiTicker();
    }

    private void exercisePcmChain() throws Exception {
        AudioProcessorChain chain = new AudioProcessorChain();
        try {
            chain.setState(false, false, true, new float[AudioEq.BANDS.length]);
            AudioProcessor.AudioFormat pcm = new AudioProcessor.AudioFormat(44_100, 1, C.ENCODING_PCM_16BIT);
            require(chain.configure(pcm).equals(pcm), "PCM configure must preserve audio format");
            chain.flush();
            require(chain.isActive() && chain.lastFormatPcm(), "configured PCM chain must be active");
            chain.setSpectrumActive(true);
            ByteBuffer input = toneBuffer(4096, 440);
            byte[] expected = new byte[input.remaining()];
            input.duplicate().get(expected);
            chain.queueInput(input);
            ByteBuffer output = chain.getOutput();
            require(output.remaining() == expected.length, "PCM output length changed");
            for (byte value : expected) require(output.get() == value, "spectrum sampling changed PCM samples");
            chain.refreshSpectrum();
            require(chain.sampledSpectrumFrames() == 4096, "active PCM spectrum did not accept actual frames");
            require(nonzero(chain.drainSpectrum()), "active PCM tone produced empty spectrum");
            chain.setSpectrumActive(false);
            chain.queueInput(toneBuffer(4096, 440));
            chain.getOutput();
            chain.refreshSpectrum();
            require(chain.sampledSpectrumFrames() == 4096, "inactive PCM spectrum still sampled frames");
            require(chain.isActive(), "hiding spectrum must preserve configured PCM processing chain");
            assertZero(chain.drainSpectrum(), "inactive PCM spectrum");
            chain.setSpectrumActive(true);
            chain.queueInput(toneBuffer(4096, 880));
            chain.getOutput();
            chain.refreshSpectrum();
            require(nonzero(chain.drainSpectrum()), "reactivated PCM spectrum stayed empty");
            chain.clearSpectrum();
            assertZero(chain.drainSpectrum(), "PCM explicit clear");
            report.append("PASS actual PCM configure/isActive/queueInput, exact sample pass-through, sampling gate, fresh restart and clear\n");
        } finally { chain.reset(); }
    }

    private void hide() throws Exception {
        require(cover == null, "cover already exists");
        cover = ReaderDeviceTestSupport.start(this, new Intent(getTargetContext(), JobsActivity.class));
        await("real audio onStop behind second Activity", () -> !flag("pageVisible") && cover.hasWindowFocus());
        assertNoUiTicker();
    }

    private void show() throws Exception {
        Activity closing = cover;
        require(closing != null, "cover missing");
        ui(() -> { closing.finish(); return null; });
        await("real audio onStart after cover finishes", () -> flag("pageVisible") && activity.hasWindowFocus());
        cover = null;
    }

    private void assertNoUiTicker() throws Exception {
        require(ui(() -> !flag("tickerScheduled")
                        && !handler().hasCallbacks((Runnable) field("ticker"))
                        && !flag("lyricWordTickerScheduled")
                        && !handler().hasCallbacks((Runnable) field("lyricWordTicker"))),
                "UI or lyric-word ticker still scheduled/pending");
    }

    private static boolean hasHighlight(TextView view, int start, int end) {
        if (view == null || !(view.getText() instanceof Spanned)) return false;
        Spanned text = (Spanned) view.getText();
        ForegroundColorSpan[] spans = text.getSpans(0, text.length(), ForegroundColorSpan.class);
        for (ForegroundColorSpan span : spans) {
            if (text.getSpanStart(span) == start && text.getSpanEnd(span) == end) return true;
        }
        return false;
    }

    private long listeningMillis() throws Exception {
        long mark = number("audioStatsMark");
        return (mediaSeconds(firstId) + mediaSeconds(secondId)) * 1000L + pendingAudioMillis()
                + (mark < 0 ? 0 : Math.max(0, SystemClock.elapsedRealtime() - mark));
    }

    private long mediaSeconds(String id) {
        try (Cursor cursor = db.rawQuery("SELECT COALESCE(SUM(seconds),0) FROM media_time WHERE source_id=?", new String[]{id})) {
            require(cursor.moveToFirst(), "missing media_time aggregate");
            return cursor.getLong(0);
        }
    }

    private String readingSnapshot() {
        StringBuilder snapshot = new StringBuilder();
        try (Cursor cursor = db.rawQuery("SELECT book_id,day,seconds,created_at FROM reading_time ORDER BY book_id,day", null)) {
            while (cursor.moveToNext()) snapshot.append(cursor.getString(0)).append('|').append(cursor.getString(1))
                    .append('|').append(cursor.getLong(2)).append('|').append(cursor.getLong(3)).append('\n');
        }
        return snapshot.toString();
    }

    private void cleanOwnRecords() {
        db.beginTransaction();
        try {
            for (String id : new String[]{firstId, secondId}) {
                db.delete("reading_sessions", "book_id=?", new String[]{id});
                db.delete("media_time", "source_id=?", new String[]{id});
                db.delete("media_sources", "id=?", new String[]{id});
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        require(mediaSeconds(firstId) == 0 && mediaSeconds(secondId) == 0, "owned media_time cleanup failed");
    }

    private void closeOwnedActivities() throws Exception {
        Activity closingCover = cover;
        AudioPlayerActivity closingAudio = activity;
        ui(() -> {
            if (closingCover != null && !closingCover.isFinishing()) closingCover.finish();
            if (closingAudio != null && !closingAudio.isFinishing()) closingAudio.finish();
            return null;
        });
        if (closingAudio != null) await("owned audio Activity destroyed", closingAudio::isDestroyed);
        if (closingCover != null) await("owned cover Activity destroyed", closingCover::isDestroyed);
        cover = null;
        activity = null;
    }

    private void capture(Context context, String token) throws Exception {
        File base = context.getExternalFilesDir(null);
        require(base != null, "externalFiles screenshot location unavailable");
        File directory = new File(base, "audio-qa");
        require(directory.isDirectory() || directory.mkdirs(), "cannot create screenshot directory");
        File image = new File(directory, "audio-lifecycle-" + token + ".png");
        Bitmap screenshot = getUiAutomation().takeScreenshot();
        require(screenshot != null, "UiAutomation screenshot returned null");
        try (FileOutputStream out = new FileOutputStream(image)) {
            require(screenshot.compress(Bitmap.CompressFormat.PNG, 100, out), "screenshot PNG compression failed");
        } finally { screenshot.recycle(); }
        report.append("SCREENSHOT ").append(image.getAbsolutePath()).append('\n');
    }

    private static Map<String, ?> copyPreferences(SharedPreferences prefs) {
        Map<String, Object> copy = new HashMap<>();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            Object value = entry.getValue();
            copy.put(entry.getKey(), value instanceof Set ? new HashSet<>((Set<?>) value) : value);
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static void restorePreferences(SharedPreferences prefs, Map<String, ?> original) {
        SharedPreferences.Editor edit = prefs.edit().clear();
        for (Map.Entry<String, ?> entry : original.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (value instanceof String) edit.putString(key, (String) value);
            else if (value instanceof Integer) edit.putInt(key, (Integer) value);
            else if (value instanceof Long) edit.putLong(key, (Long) value);
            else if (value instanceof Float) edit.putFloat(key, (Float) value);
            else if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
            else if (value instanceof Set) edit.putStringSet(key, new HashSet<>((Set<String>) value));
            else throw new AssertionError("unsupported preference type for " + key);
        }
        require(edit.commit(), "audio_player restoration commit failed");
    }

    private static String mediaId(String path) { return MediaAttribution.id(ReadingLedger.Kind.AUDIO, MediaAttribution.fileKey(path)); }

    private static ByteBuffer toneBuffer(int frames, int hz) {
        ByteBuffer buffer = ByteBuffer.allocateDirect(frames * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < frames; i++) buffer.putShort((short) Math.round(8192 * Math.sin(2 * Math.PI * hz * i / 44_100)));
        buffer.flip();
        return buffer;
    }

    private static void writeTone(File file, int hz) throws Exception {
        int frames = 90 * 44_100;
        ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(0x46464952).putInt(36 + frames * 2).putInt(0x45564157).putInt(0x20746d66)
                .putInt(16).putShort((short) 1).putShort((short) 1).putInt(44_100).putInt(88_200)
                .putShort((short) 2).putShort((short) 16).putInt(0x61746164).putInt(frames * 2);
        try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
            out.write(header.array());
            for (int offset = 0; offset < frames; offset += 4410) {
                ByteBuffer samples = toneBuffer(Math.min(4410, frames - offset), hz);
                byte[] bytes = new byte[samples.remaining()];
                samples.get(bytes);
                out.write(bytes);
            }
        }
    }

    private static boolean nonzero(float[] values) { for (float value : values) if (value > 0f) return true; return false; }
    private static void assertZero(float[] values, String label) { for (float value : values) require(value == 0f, label + " retained levels"); }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private Handler handler() throws Exception { return (Handler) field("main"); }
    private OpenLeafPlayer player() throws Exception { return (OpenLeafPlayer) field("player"); }
    private boolean flag(String name) throws Exception { return (Boolean) field(name); }
    private long number(String name) throws Exception { return ((Number) field(name)).longValue(); }
    private Object field(String name) throws Exception {
        Field field = AudioPlayerActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(activity);
    }
    private void setField(String name, Object value) throws Exception {
        Field field = AudioPlayerActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(activity, value);
    }
    private Object invoke(String name, Class<?>[] types, Object... args) throws Exception {
        Method method = AudioPlayerActivity.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(activity, args);
    }
    private <T> T ui(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        runOnMainSync(task);
        return task.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }
    private void await(String label, Callable<Boolean> condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + TIMEOUT_MS;
        do {
            if (ui(condition)) return;
            SystemClock.sleep(40);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("timed out: " + label);
    }
}
