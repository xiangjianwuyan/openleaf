package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaController;
import androidx.media3.session.MediaSession;
import androidx.media3.common.audio.AudioProcessor;

import com.google.common.util.concurrent.ListenableFuture;

import org.openleaf.reader.core.AudioEq;
import org.openleaf.reader.core.Lyrics;
import org.openleaf.reader.core.MediaAttribution;
import org.openleaf.reader.core.ReadingLedger;
import org.openleaf.reader.core.SpeechText;
import org.openleaf.reader.core.UiTokens;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

/**
 * 文件名：AudioLifecycleInstrumentation.java
 * 所属模块：Android debug / 音频生命周期设备回归
 * 文件职责：通过 MediaSessionService 的公开状态入口验证真实解码、前后台、焦点、媒体控制和睡眠定时。
 */
@TargetApi(Build.VERSION_CODES.Q)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class AudioLifecycleInstrumentation extends Instrumentation {
    private static final String QA_PACKAGE = "org.openleaf.reader.localreaderqa";
    private static final long TIMEOUT_MS = 20_000L;

    private final StringBuilder report = new StringBuilder();
    private AudioPlayerActivity activity;
    private Activity cover;
    private SQLiteDatabase db;
    private MediaController controller;
    private ListenableFuture<MediaController> controllerFuture;
    private String firstId;
    private String secondId;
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
        Map<String, ?> originalPreferences = copyPreferences(prefs);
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
            require(mediaSeconds(firstId) == 0 && mediaSeconds(secondId) == 0,
                    "random fixture identities must not have prior media-time rows");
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
            await("service-backed foreground PCM playback", () -> service() != null && player() != null
                    && player().isPlaying() && service().duration() >= 89_000
                    && ((SeekBar) field("seekBar")).isEnabled() && flag("pageVisible"));

            ExoPlayer engine = ui(this::player);
            AudioProcessorChain chain = ui(() -> service().audioChain());
            require(chain != null, "spectrum-enabled service must install the real processor chain");
            await("decoded frames and spectrum publication", () -> chain.processedFrames() > 0
                    && chain.sampledSpectrumFrames() > 0 && number("uiTickCount") >= 3);
            require(ui(() -> ((SeekBar) field("seekBar")).getProgress() > 0),
                    "visible playback progress did not advance");
            long visibleTicks = ui(() -> number("uiTickCount"));
            SystemClock.sleep(650);
            require(ui(() -> number("uiTickCount")) > visibleTicks, "visible UI ticker did not run");
            controllerFuture = new MediaController.Builder(context, session().getToken()).buildAsync();
            controller = controllerFuture.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
            require(ui(() -> controller.isConnected()), "Media3 controller did not connect to the QA session");
            capture(context, token);
            checkPlayerIcons();
            checkCoverColors(context, token);
            exercisePlayerControls();
            exerciseWordLevelLyrics();
            report.append("PASS real 90s WAV, MediaSessionService player, foreground progress/ticks and decoded spectrum; frames=")
                    .append(chain.processedFrames()).append('\n');

            hide();
            long[] hiddenStart = ui(() -> new long[]{number("uiTickCount"), service().position(),
                    chain.sampledSpectrumFrames(), SystemClock.elapsedRealtime()});
            SystemClock.sleep(1800);
            long[] hiddenEnd = ui(() -> new long[]{number("uiTickCount"), service().position(),
                    chain.sampledSpectrumFrames(), SystemClock.elapsedRealtime()});
            require(ui(() -> player() == engine && service().isPlaying()),
                    "hiding the Activity replaced or paused the service-owned player");
            require(hiddenEnd[1] - hiddenStart[1] >= 1000, "background service position did not advance");
            require(hiddenEnd[0] == hiddenStart[0], "hidden Activity UI ticker continued");
            require(hiddenEnd[2] == hiddenStart[2], "hidden Activity spectrum sampling continued");
            assertNoUiTicker();
            assertZero(chain.drainSpectrum(), "hidden spectrum");
            report.append("PASS hidden Activity keeps the same service player advancing with UI/spectrum sampling stopped\n");
            show();
            await("foreground UI ticker and progress resume", () -> flag("pageVisible")
                    && number("uiTickCount") > hiddenEnd[0]
                    && Math.abs(((SeekBar) field("seekBar")).getProgress() - service().position()) < 800);

            ui(() -> { service().seekTo(10_000); return null; });
            await("service seek reaches requested position", () -> Math.abs(service().position() - 10_000) < 700);
            ui(() -> { service().play(); return null; });
            await("fresh decoded spectrum after service seek", () -> service().isPlaying()
                    && chain.sampledSpectrumFrames() > hiddenEnd[2] && nonzero(chain.drainSpectrum()));
            ui(() -> { controller.pause(); return null; });
            await("MediaController pause reaches service player", () -> !service().isPlaying());
            assertNoUiTicker();
            report.append("PASS service seek and MediaController pause stop Activity refresh work\n");

            exerciseFocusCompetition(context);
            exerciseSleep();
            exerciseTrackSwitch(firstPath, secondPath, engine);
            if (globalMediaKeys) exerciseGlobalMediaKeys();
            require(readingBefore.equals(readingSnapshot()), "audio playback wrote reading_time");
            report.append("PASS audio playback did not modify reading_time\n");
        } catch (Throwable error) {
            failure = error;
            throw error;
        } finally {
            try {
                closeOwnedActivities();
                releaseController();
                stopOwnedService();
                if (db != null) cleanOwnRecords();
                restorePreferences(prefs, originalPreferences);
                require(copyPreferences(prefs).equals(originalPreferences),
                        "audio_player preferences were not restored exactly");
                require(!first.exists() || first.delete(), "could not remove owned first WAV");
                require(!second.exists() || second.delete(), "could not remove owned second WAV");
                report.append("PASS cleanup: owned activities/service/files/DB rows removed and preferences restored\n");
            } catch (Throwable cleanup) {
                if (failure != null) failure.addSuppressed(cleanup);
                else if (cleanup instanceof Exception) throw (Exception) cleanup;
                else throw cleanup;
            }
        }
    }

    /** 直接检查绘制后的图标，避免按钮边界居中却把图标画在顶部或文字左侧。 */
    private void checkPlayerIcons() throws Exception {
        boolean centered = ui(() -> {
            View root = activity.getWindow().getDecorView();
            boolean ok = true;
            for (String label : new String[]{"返回", "更多播放操作", "上一首", "下一首"}) {
                ok &= centeredIcon(findLabel(root, label), UiTokens.Role.PRIMARY);
            }
            ok &= centeredIcon((View) field("shuffleView"), UiTokens.Role.SECONDARY);
            ok &= centeredIcon((View) field("repeatView"), UiTokens.Role.SECONDARY);
            ok &= centeredIcon(findLabel(root, "暂停"), UiTokens.Role.ON_ACCENT);
            for (String label : new String[]{"歌词", "队列", "音效"}) {
                ViewGroup tool = (ViewGroup) findLabel(root, label);
                ok &= centeredIcon(tool.getChildAt(0), UiTokens.Role.SECONDARY);
            }
            return ok;
        });
        click("暂停");
        await("pause from player button", () -> !service().isPlaying());
        centered &= ui(() -> centeredIcon((View) field("playButton"), UiTokens.Role.ON_ACCENT));
        require(centered, "audio icon outside center tolerance");
    }

    /** 在同一首暂停曲目上模拟封面迟到与替换，验证媒体通知、选中态和清空回退。 */
    private void checkCoverColors(Context context, String token) throws Exception {
        click("随机播放：关");
        click("循环播放：关");
        var item = ui(() -> player().getCurrentMediaItem());
        long position = ui(() -> player().getCurrentPosition());
        for (int color : new int[]{0xffd86040, 0xff2464bd, 0}) {
            var metadata = item.mediaMetadata.buildUpon();
            if (color != 0) {
                Bitmap art = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
                art.eraseColor(color);
                var out = new java.io.ByteArrayOutputStream();
                art.compress(Bitmap.CompressFormat.PNG, 100, out);
                art.recycle();
                metadata.setArtworkData(out.toByteArray(), androidx.media3.common.MediaMetadata.PICTURE_TYPE_FRONT_COVER);
            }
            var updated = item.buildUpon().setMediaMetadata(metadata.build()).build();
            ui(() -> { player().replaceMediaItem(player().getCurrentMediaItemIndex(), updated); return null; });
            await("paused cover " + Integer.toHexString(color), () -> {
                int accent = ((SeekBar) field("seekBar")).getProgressTintList().getDefaultColor();
                if (color == 0) return accent == Ui.color(activity, UiTokens.Role.PRIMARY);
                return color == 0xffd86040 ? android.graphics.Color.red(accent) > android.graphics.Color.blue(accent) + 40
                        : android.graphics.Color.blue(accent) > android.graphics.Color.red(accent) + 40;
            });
            require(ui(() -> {
                int accent = ((SeekBar) field("seekBar")).getProgressTintList().getDefaultColor();
                report.append("cover ").append(Integer.toHexString(color)).append(" accent ")
                        .append(Integer.toHexString(accent)).append('\n');
                for (String name : new String[]{"shuffleView", "repeatView"}) {
                    View mode = (View) field(name);
                    if (!mode.isSelected() || !centeredIcon(mode, UiTokens.Role.ON_ACCENT)) return false;
                }
                return centeredIcon((View) field("previousButton"), accent)
                        && centeredIcon((View) field("nextButton"), accent)
                        && !player().isPlaying() && player().getCurrentPosition() == position;
            }), "cover changed button presentation or moved playback");
            if (color != 0) {
                waitForIdleSync();
                capture(context, token + "-" + Integer.toHexString(color));
            }
        }
        click("循环播放：单曲");
        click("循环播放：全部");
        click("随机播放：开");
        require(ui(() -> !((View) field("shuffleView")).isSelected() && !((View) field("repeatView")).isSelected()),
                "mode selection not cleared");
    }

    private boolean centeredIcon(View view, UiTokens.Role role) {
        return centeredIcon(view, Ui.color(activity, role));
    }

    /** 按实际前景色取包围盒，允许播放三角形的光学补偿和像素取整。 */
    private boolean centeredIcon(View view, int color) {
        int w = view.getWidth(), h = view.getHeight();
        Bitmap image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Rect ink = new Rect();
        try {
            view.draw(new Canvas(image));
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    if (image.getPixel(x, y) == color) ink.union(x, y, x + 1, y + 1);
                }
            }
        } finally {
            image.recycle();
        }
        float dx = ink.exactCenterX() - w / 2f, dy = ink.exactCenterY() - h / 2f;
        report.append("icon ").append(view.getContentDescription() != null ? view.getContentDescription()
                : ((View) view.getParent()).getContentDescription()).append(" offset px=")
                .append(dx).append(',').append(dy).append(" ink=").append(ink).append('\n');
        int tolerance = Ui.dp(activity, 2);
        return !ink.isEmpty() && Math.abs(dx) <= tolerance && Math.abs(dy) <= tolerance;
    }

    /** 走真实菜单、歌词行和播放器；只拨快夹具的定时起点，不修改系统时间。 */
    private void exercisePlayerControls() throws Exception {
        ui(() -> { service().pause(); service().seekTo(2000L); return null; });
        await("paused lyric fixture", () -> !service().isPlaying() && service().position() == 2000L);
        for (int minutes : new int[]{15, 30}) {
            click("更多播放操作");
            click("切换睡眠定时");
            await("sleep countdown visible", () -> {
                TextView label = (TextView) field("sleepView");
                long left = ((SpeechText.SleepTimer) field("sleepTimer")).remainingSeconds(SystemClock.elapsedRealtime());
                return label.isShown() && label.getText().toString().contains(":")
                        && left <= minutes * 60L && left > minutes * 60L - 10;
            });
        }
        ui(() -> {
            SpeechText.SleepTimer timer = (SpeechText.SleepTimer) field("sleepTimer");
            timer.setMinutes(SystemClock.elapsedRealtime() - 16 * 60_000L, 30);
            invoke("refreshSleepText", new Class<?>[0]);
            return null;
        });
        click("更多播放操作");
        click("切换睡眠定时");
        long remaining = ui(() -> ((SpeechText.SleepTimer) field("sleepTimer"))
                .remainingSeconds(SystemClock.elapsedRealtime()));
        report.append("30 min preset after 16 min, next click: remainingSeconds=").append(remaining).append('\n');

        Lyrics.Doc doc = Lyrics.parse("[00:00.00]起点\n[00:10.00]定位句\n"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        ui(() -> {
            invoke("setLyrics", new Class<?>[]{List.class}, doc.lines);
            invoke("toggleImmersiveLyrics", new Class<?>[0]);
            return null;
        });
        click("更多播放操作");
        click("调节歌词时间偏移");
        click("定位句");
        long stage = ui(() -> service().position());
        int progress = ui(() -> ((SeekBar) field("seekBar")).getProgress());
        ui(() -> { service().seekTo(2000L); return null; });
        click("歌词");
        click("00:10  定位句");
        long sheet = ui(() -> service().position());
        report.append("10s lyric at +500ms: stage=").append(stage).append(", progress=")
                .append(progress).append(", sheet=").append(sheet).append('\n');
        require(remaining == -1L, "30 minute preset restarted instead of switching off");
        require(stage == 9500L && sheet == 9500L && progress == 9500,
                "lyric click did not apply the current offset to playback and progress");
        ui(() -> {
            invoke("toggleImmersiveLyrics", new Class<?>[0]);
            setActivityField("lyricOffsetMs", 0L);
            service().play();
            return null;
        });
    }

    /** 弹窗和 Activity 属于不同窗口，按可见文案找到控件后点击其可操作父级。 */
    private void click(String label) throws Exception {
        await("click " + label, () -> {
            for (View root : WindowInspector.getGlobalWindowViews()) {
                if (!root.hasWindowFocus()) continue;
                View view = findLabel(root, label);
                while (view != null && !view.isClickable()) {
                    view = view.getParent() instanceof View parent ? parent : null;
                }
                if (view != null && view.isEnabled()) return view.performClick();
            }
            return false;
        });
        waitForIdleSync();
    }

    private View findLabel(View view, String label) {
        if (!view.isShown()) return null;
        if (label.contentEquals(String.valueOf(view.getContentDescription()))
                || (view instanceof TextView text && label.contentEquals(text.getText()))) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findLabel(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    /** 验证真实解码帧、绘制采样开关和停用后无残留谱线。 */
    private void exercisePcmChain() {
        AudioProcessorChain chain = new AudioProcessorChain();
        try {
            chain.setState(false, false, true, new float[AudioEq.BANDS.length]);
            chain.setSpectrumActive(true);
            chain.configure(new AudioProcessor.AudioFormat(44_100, 1, C.ENCODING_PCM_16BIT));
            ByteBuffer input = toneBuffer(4096, 880);
            ByteBuffer expected = input.asReadOnlyBuffer();
            chain.queueInput(input);
            ByteBuffer output = chain.getOutput();
            require(input.position() == input.limit(), "PCM input was not consumed");
            require(output.remaining() == expected.remaining(), "PCM processor changed the byte count");
            while (expected.hasRemaining()) {
                require(expected.get() == output.get(), "disabled DSP changed PCM bytes");
            }
            chain.refreshSpectrum();
            require(nonzero(chain.drainSpectrum()), "active PCM sampling produced no spectrum");
            chain.setSpectrumActive(false);
            chain.clearSpectrum();
            chain.queueInput(toneBuffer(4096, 440));
            chain.refreshSpectrum();
            assertZero(chain.drainSpectrum(), "inactive PCM spectrum");
            chain.setSpectrumActive(true);
            chain.queueInput(toneBuffer(4096, 440));
            chain.refreshSpectrum();
            require(nonzero(chain.drainSpectrum()), "reactivated PCM spectrum stayed empty");
            chain.clearSpectrum();
            assertZero(chain.drainSpectrum(), "PCM explicit clear");
            report.append("PASS PCM pass-through, spectrum active/inactive gate and clear\n");
        } catch (Exception error) {
            throw new AssertionError("PCM processor fixture failed", error);
        } finally {
            chain.reset();
        }
    }

    /** Verify the compact and immersive lyrics use the same service position and stop/start lifecycle. */
    private void exerciseWordLevelLyrics() throws Exception {
        String source = "[00:10.00]<00:10.20>你<00:10.40>好\n";
        Lyrics.Doc doc = Lyrics.parse(source.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        require(doc != null && doc.lines.size() == 1 && doc.lines.get(0).wordTimings.size() == 2,
                "enhanced LRC fixture did not produce two word timings");
        ui(() -> { service().seekTo(10_000); return null; });
        await("service playback resumes after lyric fixture seek", () -> service().isPlaying());
        ui(() -> {
            invoke("setLyrics", new Class<?>[]{List.class}, doc.lines);
            long position = service().position();
            setActivityField("lyricOffsetMs", 10_200L - position);
            invoke("updateLyrics", new Class<?>[]{long.class}, position);
            return null;
        });
        await("compact lyric highlights first word", () -> hasHighlight((TextView) field("lyricView"), 0, 1));
        require(ui(() -> flag("lyricWordTickerScheduled")
                        && handler().hasCallbacks((Runnable) field("lyricWordTicker"))),
                "word ticker was not scheduled during timed playback");

        long started = SystemClock.uptimeMillis();
        ui(() -> { setActivityField("lyricOffsetMs", (Long) field("lyricOffsetMs") + 200L); return null; });
        await("word ticker advances compact highlight", () -> hasHighlight(
                (TextView) field("lyricView"), 1, 2));
        require(SystemClock.uptimeMillis() - started < 700L, "word highlight did not advance on its ticker");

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
            setActivityField("lyricOffsetMs", 0L);
            return null;
        });
        report.append("PASS timed lyric spans, immersive highlight and visible ticker lifecycle\n");
    }

    /** Verify a real second app focus request pauses and resumes the Media3 service. */
    private void exerciseFocusCompetition(Context context) throws Exception {
        ui(() -> { controller.play(); return null; });
        await("service playback before focus competition", () -> service().isPlaying());
        AudioManager manager = context.getSystemService(AudioManager.class);
        Handler focusHandler = new Handler(context.getMainLooper());
        AudioFocusRequest request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener(change -> { }, focusHandler)
                .build();

        require(ui(() -> service().isPlaying()), "service must be playing before focus competition");
        int grant = manager.requestAudioFocus(request);
        require(grant == AudioManager.AUDIOFOCUS_REQUEST_GRANTED, "system denied isolated focus request: " + grant);
        try {
            await("transient focus loss pauses service playback", () -> !service().isPlaying());
        } finally {
            manager.abandonAudioFocusRequest(request);
        }
        await("focus gain resumes service playback", () -> service().isPlaying());

        grant = manager.requestAudioFocus(request);
        require(grant == AudioManager.AUDIOFOCUS_REQUEST_GRANTED, "system denied second isolated focus request");
        await("second transient focus loss pauses service playback", () -> !service().isPlaying());
        ui(() -> { controller.pause(); return null; });
        manager.abandonAudioFocusRequest(request);
        SystemClock.sleep(750);
        require(ui(() -> !service().isPlaying()),
                "focus release resumed playback after explicit MediaController pause");
        report.append("PASS system transient focus loss/gain; MediaController pause prevents focus-release resume\n");
    }

    /** Verify that sleep expiry pauses the shared service and cancels its ticker. */
    private void exerciseSleep() throws Exception {
        ui(() -> { controller.play(); return null; });
        await("playback before sleep timer", () -> service().isPlaying());
        ui(() -> {
            invoke("setSleep", new Class<?>[]{int.class}, 1);
            return null;
        });
        require(ui(() -> handler().hasCallbacks((Runnable) field("sleepTicker"))),
                "sleep ticker was not scheduled");
        ui(() -> { expireSleep(); return null; });
        await("sleep expiry pauses service", () -> flag("sleepFired") && !service().isPlaying());
        require(ui(() -> ((SpeechText.SleepTimer) field("sleepTimer")).kind()
                        == SpeechText.SleepTimer.Kind.OFF
                        && !handler().hasCallbacks((Runnable) field("sleepTicker"))),
                "expired sleep timer retained state or callback");
        ui(() -> { invoke("resumePlayback", new Class<?>[0]); return null; });
        await("explicit playback resumes after sleep", () -> service().isPlaying() && !flag("sleepFired"));
        report.append("PASS sleep expiry pauses service, clears timer callback, and explicit play resumes\n");
    }

    /** 切歌复用服务内的同一 ExoPlayer，并按稳定文件 URI 更新当前曲目。 */
    private void exerciseTrackSwitch(String firstPath, String secondPath, ExoPlayer originalEngine) throws Exception {
        require(ui(() -> firstPath.equals(service().currentUri())),
                "initial service URI differs from the first fixture");
        ui(() -> { invoke("switchTrack", new Class<?>[]{int.class}, 1); return null; });
        await("second service item starts", () -> secondPath.equals(service().currentUri()) && service().isPlaying());
        require(ui(() -> player() == originalEngine), "track switch replaced the service-owned ExoPlayer");
        ui(() -> { controller.pause(); return null; });
        await("second item pauses", () -> !service().isPlaying());
        require(ui(() -> firstPath.equals(service().queueSnapshot().get(0))
                        && secondPath.equals(service().queueSnapshot().get(1))),
                "service queue order changed during track switch");
        report.append("PASS next track transition reuses the service ExoPlayer and preserves queue identity\n");
    }

    private void exerciseGlobalMediaKeys() throws Exception {
        ui(() -> { controller.play(); return null; });
        await("service playing before global media dispatch", () -> service().isPlaying());
        globalKey("pause");
        await("Android global media pause reaches service", () -> !service().isPlaying());
        globalKey("play");
        await("Android global media play reaches service", () -> service().isPlaying());
        globalKey("pause");
        await("Android global media final pause reaches service", () -> !service().isPlaying());
        report.append("PASS Android global media routing: pause/play/pause on isolated QA session\n");
    }

    private void globalKey(String key) throws Exception {
        String target = "(no media button target reported)";
        for (String line : shell("dumpsys media_session").split("\n")) {
            if (line.trim().startsWith("Media button session is ")) {
                target = line.trim();
                break;
            }
        }
        require(target.startsWith("Media button session is " + QA_PACKAGE + "/"),
                "global key " + key + " not sent: " + target);
        String result = shell("cmd media_session dispatch " + key);
        require(result.trim().isEmpty(), "unexpected global media dispatch output: " + result.trim());
    }

    private String shell(String command) throws IOException {
        try (var input = new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                getUiAutomation().executeShellCommand(command));
             var output = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[1024];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return output.toString("UTF-8");
        }
    }

    /** 只推进 QA 实例的睡眠状态机，不修改生产时间源或等待一分钟。 */
    private void expireSleep() throws Exception {
        SpeechText.SleepTimer timer = (SpeechText.SleepTimer) field("sleepTimer");
        require(timer.kind() == SpeechText.SleepTimer.Kind.MINUTES, "setSleep did not set MINUTES");
        timer.setMinutes(SystemClock.elapsedRealtime() - 60_001L, 1);
        ((Runnable) field("sleepTicker")).run();
    }

    private void hide() throws Exception {
        require(cover == null, "cover already exists");
        cover = ReaderDeviceTestSupport.start(this, new Intent(getTargetContext(), JobsActivity.class));
        await("audio Activity stopped behind second Activity", () -> !flag("pageVisible") && cover.hasWindowFocus());
        assertNoUiTicker();
    }

    private void show() throws Exception {
        Activity closing = cover;
        require(closing != null, "cover missing");
        ui(() -> { closing.finish(); return null; });
        await("audio Activity resumes after cover closes", () -> flag("pageVisible") && activity.hasWindowFocus());
        cover = null;
    }

    private void assertNoUiTicker() throws Exception {
        require(ui(() -> !flag("tickerScheduled")
                        && !handler().hasCallbacks((Runnable) field("ticker"))
                        && !flag("lyricWordTickerScheduled")
                        && !handler().hasCallbacks((Runnable) field("lyricWordTicker"))),
                "UI or lyric-word ticker remained scheduled while audio Activity was hidden or paused");
    }

    private long mediaSeconds(String id) {
        try (Cursor cursor = db.rawQuery(
                "SELECT COALESCE(SUM(seconds),0) FROM media_time WHERE source_id=?", new String[]{id})) {
            require(cursor.moveToFirst(), "missing media_time aggregate");
            return cursor.getLong(0);
        }
    }

    private String readingSnapshot() {
        StringBuilder snapshot = new StringBuilder();
        try (Cursor cursor = db.rawQuery(
                "SELECT book_id,day,seconds,created_at FROM reading_time ORDER BY book_id,day", null)) {
            while (cursor.moveToNext()) {
                snapshot.append(cursor.getString(0)).append('|').append(cursor.getString(1)).append('|')
                        .append(cursor.getLong(2)).append('|').append(cursor.getLong(3)).append('\n');
            }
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
        } finally {
            db.endTransaction();
        }
        require(mediaSeconds(firstId) == 0 && mediaSeconds(secondId) == 0, "owned media-time cleanup failed");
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

    private void releaseController() throws Exception {
        ui(() -> {
            if (controllerFuture != null) {
                MediaController.releaseFuture(controllerFuture);
                controllerFuture = null;
                controller = null;
            } else if (controller != null) {
                controller.release();
                controller = null;
            }
            return null;
        });
    }

    private void stopOwnedService() throws Exception {
        OpenLeafMediaService current = OpenLeafMediaService.getInstance();
        if (current == null) return;
        ui(() -> { current.stopAndClose(); return null; });
        await("owned audio service released", () -> OpenLeafMediaService.getInstance() == null);
    }

    private void capture(Context context, String token) throws Exception {
        File base = context.getExternalFilesDir(null);
        require(base != null, "externalFiles screenshot location unavailable");
        File directory = new File(base, "audio-qa");
        require(directory.isDirectory() || directory.mkdirs(), "cannot create screenshot directory");
        File image = new File(directory, "audio-lifecycle-" + token + ".png");
        android.graphics.Bitmap screenshot = getUiAutomation().takeScreenshot();
        require(screenshot != null, "UiAutomation screenshot returned null");
        try (FileOutputStream out = new FileOutputStream(image)) {
            require(screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out),
                    "screenshot PNG compression failed");
        } finally {
            screenshot.recycle();
        }
        report.append("SCREENSHOT ").append(image.getAbsolutePath()).append('\n');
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

    private static String mediaId(String path) {
        return MediaAttribution.id(ReadingLedger.Kind.AUDIO, MediaAttribution.fileKey(path));
    }

    private static ByteBuffer toneBuffer(int frames, int hz) {
        ByteBuffer buffer = ByteBuffer.allocateDirect(frames * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < frames; i++) {
            buffer.putShort((short) Math.round(8192 * Math.sin(2 * Math.PI * hz * i / 44_100)));
        }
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

    private static boolean nonzero(float[] values) {
        for (float value : values) if (value > 0f) return true;
        return false;
    }

    private static void assertZero(float[] values, String label) {
        for (float value : values) require(value == 0f, label + " retained levels");
    }

    private static Map<String, ?> copyPreferences(SharedPreferences prefs) {
        return new HashMap<>(prefs.getAll());
    }

    private static void restorePreferences(SharedPreferences prefs, Map<String, ?> values) {
        SharedPreferences.Editor editor = prefs.edit().clear();
        for (Map.Entry<String, ?> item : values.entrySet()) {
            Object value = item.getValue();
            if (value instanceof Boolean) editor.putBoolean(item.getKey(), (Boolean) value);
            else if (value instanceof Integer) editor.putInt(item.getKey(), (Integer) value);
            else if (value instanceof Long) editor.putLong(item.getKey(), (Long) value);
            else if (value instanceof Float) editor.putFloat(item.getKey(), (Float) value);
            else if (value instanceof String) editor.putString(item.getKey(), (String) value);
            else if (value instanceof java.util.Set) {
                @SuppressWarnings("unchecked")
                java.util.Set<String> set = (java.util.Set<String>) value;
                editor.putStringSet(item.getKey(), set);
            }
        }
        require(editor.commit(), "could not restore isolated audio preferences");
    }

    private OpenLeafMediaService service() {
        return OpenLeafMediaService.getInstance();
    }

    private MediaSession session() {
        OpenLeafMediaService current = service();
        return current == null ? null : current.onGetSession(null);
    }

    /** 通过 MediaSession 返回的当前播放器读取状态，不再依赖 Activity 内已移除的 player 字段。 */
    private ExoPlayer player() {
        MediaSession current = session();
        return current == null ? null : (ExoPlayer) current.getPlayer();
    }

    private Handler handler() throws Exception {
        return (Handler) field("main");
    }

    private boolean flag(String name) throws Exception {
        return (Boolean) field(name);
    }

    private long number(String name) throws Exception {
        return ((Number) field(name)).longValue();
    }

    private Object field(String name) throws Exception {
        Field field = AudioPlayerActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(activity);
    }

    private void setActivityField(String name, Object value) throws Exception {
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
        java.util.concurrent.FutureTask<T> task = new java.util.concurrent.FutureTask<>(action);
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

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
