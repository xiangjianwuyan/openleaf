package org.openleaf.reader;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.audio.AudioOffloadSupport;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import org.openleaf.reader.core.AudioDsp;
import org.openleaf.reader.core.CueSheetParser;
import org.openleaf.reader.core.GaplessQueuePolicy;
import org.openleaf.reader.core.PlaybackQueue;
import org.openleaf.reader.core.ReplayGainPolicy;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * v0.73.0 本地音频后台播放服务（基于 Media3 {@link MediaSessionService}）。
 *
 * <p>核心能力：
 * <ul>
 *   <li><b>真正后台播放与通知栏媒控</b>：离开 {@link AudioPlayerActivity} 或锁屏后不中断播放，
 *       由 Media3 自动接管前台服务、通知栏/锁屏控制、耳机/蓝牙媒体键、音频焦点与拔出暂停。</li>
 *   <li><b>真 Gapless 无缝切歌</b>：将完整播放队列作为 ExoPlayer 多条目 Timeline 管理，
 *       复用同一 {@link ExoPlayer} 与 {@link AudioProcessorChain}，切歌/插队/随机均不销毁管线。</li>
 *   <li><b>ReplayGain 自动响度平衡</b>：后台线程仅读取音频前 256 KiB 头部提取 ID3v2/FLAC/Ogg/MP4 标签，
 *       结合单曲/专辑模式、前级增益与防削波规则，零重建实时注入 {@link AudioProcessorChain}。</li>
 * </ul>
 */
// 查询当前媒体等稳定接口不要求调用者了解 Media3 内部的音频处理链。
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public final class OpenLeafMediaService extends MediaSessionService {
    private static final String SESSION_ID = "openleaf_audio_session";
    private static final int REPLAY_GAIN_CACHE_MAX = 128;

    public interface StateListener {
        default void onMediaItemTransition(int index, String uri) { }
        default void onIsPlayingChanged(boolean playing) { }
        default void onPlaybackStateChanged(int state) { }
        default void onPlayerError(String reason) { }
        default void onTracksChanged() { }
        /** 封面可以在音轨就绪后单独到达，暂停时也需要刷新界面。 */
        default void onMetadataChanged() { }
        default void onPositionDiscontinuity() { }
        default void onReplayGainUpdated(ReplayGainPolicy.Tag tag, float effectiveDb) { }
        default void onServiceReleased() { }
    }

    private static volatile OpenLeafMediaService instance;
    // The RN bridge reads this snapshot off the player thread.
    private volatile String selectedUri = "";
    public String selectedUriSnapshot() { return selectedUri; }
    private static final CopyOnWriteArrayList<StateListener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<Runnable> PENDING_READY = new CopyOnWriteArrayList<>();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService rgExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "openleaf-replaygain");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, ReplayGainPolicy.Tag> rgCache = Collections.synchronizedMap(
            new LinkedHashMap<String, ReplayGainPolicy.Tag>(32, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, ReplayGainPolicy.Tag> eldest) {
                    return size() > REPLAY_GAIN_CACHE_MAX;
                }
            });

    private ExoPlayer exoPlayer;
    private MediaSession mediaSession;
    private AudioProcessorChain audioChain;
    private final List<String> queueUris = new ArrayList<>();
    private GaplessQueuePolicy.RepeatMode repeatMode = GaplessQueuePolicy.RepeatMode.NONE;

    private int replayGainMode = ReplayGainPolicy.MODE_OFF;
    private float replayGainPreampDb = 0f;
    private boolean replayGainPreventClipping = true;
    private ReplayGainPolicy.Tag currentRgTag = ReplayGainPolicy.Tag.EMPTY;
    private float currentRgDb = 0f;
    private volatile String activeRgUri = "";
    private Runnable fadeRunnable;

    @Nullable public static OpenLeafMediaService getInstance() { return instance; }

    public static void addListener(StateListener listener) {
        if (listener != null) LISTENERS.addIfAbsent(listener);
    }

    public static void removeListener(StateListener listener) {
        if (listener != null) LISTENERS.remove(listener);
    }

    /** 启动后台音频服务（非破坏性，已运行时直接复用）。 */
    public static void ensureStarted(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        try {
            app.startService(new Intent(app, OpenLeafMediaService.class));
        } catch (IllegalStateException ignored) {
            // Android 12+ 后台限制兜底：用户回到前台 Activity 后会再次触发启动
        }
    }

    /** 在服务就绪后于主线程执行回调；若已运行则立即执行，避免 Activity 启动时的竞态。 */
    public static void runWhenReady(Context context, Runnable action) {
        if (action == null) return;
        if (instance != null) {
            action.run();
            return;
        }
        PENDING_READY.add(action);
        ensureStarted(context);
    }

    /** 停止播放并主动结束后台服务（仅用于用户显式点击「停止并退出」）。 */
    public void stopAndClose() {
        if (exoPlayer != null) {
            exoPlayer.stop();
            exoPlayer.clearMediaItems();
        }
        queueUris.clear();
        stopSelf();
    }

    @Override public void onCreate() {
        super.onCreate();
        audioChain = new AudioProcessorChain();
        DefaultAudioSink sink = new DefaultAudioSink.Builder()
                .setAudioProcessors(new androidx.media3.common.audio.AudioProcessor[]{audioChain})
                .setAudioOffloadSupportProvider((format, attrs) -> AudioOffloadSupport.DEFAULT_UNSUPPORTED)
                .build();
        DefaultRenderersFactory rf = new DefaultRenderersFactory(this) {
            @Override protected AudioSink buildAudioSink(Context context, boolean enableFloatOutput, boolean enableAudioTrackPlaybackParams) {
                return sink;
            }
        };
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();
        exoPlayer = new ExoPlayer.Builder(this, rf)
                .setAudioAttributes(attributes, true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_LOCAL)
                .build();
        exoPlayer.addListener(playerListener);

        Intent openIntent = new Intent(this, AudioPlayerActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent sessionActivity = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        mediaSession = new MediaSession.Builder(this, exoPlayer)
                .setId(SESSION_ID)
                .setSessionActivity(sessionActivity)
                .build();
        instance = this;
        List<Runnable> pending = new ArrayList<>(PENDING_READY);
        PENDING_READY.clear();
        for (Runnable r : pending) r.run();
    }

    @Nullable @Override public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return mediaSession;
    }

    @Override public void onTaskRemoved(@Nullable Intent rootIntent) {
        if (exoPlayer == null || !exoPlayer.getPlayWhenReady() || exoPlayer.getMediaItemCount() == 0) {
            stopSelf();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy() {
        if (instance == this) instance = null;
        if (fadeRunnable != null) {
            main.removeCallbacks(fadeRunnable);
            fadeRunnable = null;
        }
        rgExecutor.shutdownNow();
        if (audioChain != null) audioChain.setSpectrumActive(false);
        if (mediaSession != null) {
            mediaSession.release();
            mediaSession = null;
        }
        if (exoPlayer != null) {
            exoPlayer.removeListener(playerListener);
            exoPlayer.release();
            exoPlayer = null;
        }
        for (StateListener l : LISTENERS) l.onServiceReleased();
        super.onDestroy();
    }

    private final Player.Listener playerListener = new Player.Listener() {
        @Override public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
            int idx = currentIndex();
            String uri = currentUri();
            selectedUri = mediaItem == null ? "" : uri;
            if (audioChain != null) audioChain.clearSpectrum();
            applyReplayGainForUri(uri);
            prefetchNextReplayGain(idx);
            for (StateListener l : LISTENERS) l.onMediaItemTransition(idx, uri);
        }

        @Override public void onIsPlayingChanged(boolean isPlaying) {
            for (StateListener l : LISTENERS) l.onIsPlayingChanged(isPlaying);
        }

        @Override public void onPlaybackStateChanged(int playbackState) {
            for (StateListener l : LISTENERS) l.onPlaybackStateChanged(playbackState);
        }

        @Override public void onPlayerError(PlaybackException error) {
            String msg = error == null ? "未知错误" : ("未知错误（" + error.getClass().getSimpleName() + "）");
            for (StateListener l : LISTENERS) l.onPlayerError(msg);
        }

        @Override public void onTracksChanged(Tracks tracks) {
            for (StateListener l : LISTENERS) l.onTracksChanged();
        }

        @Override public void onMediaMetadataChanged(MediaMetadata metadata) {
            for (StateListener l : LISTENERS) l.onMetadataChanged();
        }

        @Override public void onPositionDiscontinuity(Player.PositionInfo oldPosition,
                                                      Player.PositionInfo newPosition, int reason) {
            if (audioChain != null) audioChain.clearSpectrum();
            for (StateListener l : LISTENERS) l.onPositionDiscontinuity();
        }
    };

    // ==================== 队列与 Gapless 播控 ====================

    public void setQueue(List<String> uris, List<String> titles, int startIndex,
                         long startPositionMs, boolean autoPlay, boolean forceSeek) {
        if (exoPlayer == null) return;
        if (uris == null || uris.isEmpty()) {
            queueUris.clear();
            exoPlayer.clearMediaItems();
            currentRgTag = ReplayGainPolicy.Tag.EMPTY;
            currentRgDb = 0f;
            activeRgUri = "";
            if (audioChain != null) audioChain.setReplayGainLinear(1f);
            return;
        }
        int clamped = GaplessQueuePolicy.clampIndex(startIndex, uris.size());
        boolean rebuild = GaplessQueuePolicy.shouldRebuildPlaylist(queueUris, uris);
        if (rebuild) {
            queueUris.clear();
            queueUris.addAll(uris);
            List<MediaItem> items = new ArrayList<>(uris.size());
            for (int i = 0; i < uris.size(); i++) {
                String title = (titles != null && i < titles.size()) ? titles.get(i) : "";
                items.add(buildMediaItem(uris.get(i), title));
            }
            exoPlayer.setMediaItems(items, clamped, startPositionMs > 0 ? startPositionMs : C.TIME_UNSET);
            exoPlayer.prepare();
        } else if (forceSeek || clamped != exoPlayer.getCurrentMediaItemIndex() || startPositionMs > 0) {
            exoPlayer.seekTo(clamped, Math.max(0L, startPositionMs));
            if (exoPlayer.getPlaybackState() == Player.STATE_IDLE || exoPlayer.getPlaybackState() == Player.STATE_ENDED) {
                exoPlayer.prepare();
            }
        }
        if (autoPlay) {
            startFadeIn();
            exoPlayer.play();
        } else {
            exoPlayer.pause();
        }
        applyReplayGainForUri(uris.get(clamped));
        prefetchNextReplayGain(clamped);
    }

    /** 无缝插队到下一首，不打断当前正在播放的曲目。 */
    public void insertNext(String uri, String title) {
        if (exoPlayer == null || uri == null || uri.isEmpty()) return;
        int cur = currentIndex();
        int insertPos = PlaybackQueue.insertNextIndex(cur, queueUris.size());
        queueUris.add(insertPos, uri);
        exoPlayer.addMediaItem(insertPos, buildMediaItem(uri, title));
        if (exoPlayer.getMediaItemCount() == 1) {
            exoPlayer.prepare();
        }
        prefetchNextReplayGain(currentIndex());
    }

    /** 无缝追加多首曲目到队尾，不打断当前播放。 */
    public void appendTracks(List<String> uris, List<String> titles) {
        if (exoPlayer == null || uris == null || uris.isEmpty()) return;
        List<MediaItem> items = new ArrayList<>(uris.size());
        for (int i = 0; i < uris.size(); i++) {
            String u = uris.get(i);
            if (u == null || u.isEmpty()) continue;
            String title = (titles != null && i < titles.size()) ? titles.get(i) : "";
            queueUris.add(u);
            items.add(buildMediaItem(u, title));
        }
        if (!items.isEmpty()) {
            exoPlayer.addMediaItems(items);
            if (exoPlayer.getPlaybackState() == Player.STATE_IDLE) {
                exoPlayer.prepare();
            }
            prefetchNextReplayGain(currentIndex());
        }
    }

    /** 随机/还原队列顺序时保留当前正在播放的 MediaItem 不断流。 */
    public void reorderQueuePreservingCurrent(List<String> newUris, List<String> newTitles, int newCurrentIndex) {
        if (exoPlayer == null || newUris == null || newUris.isEmpty()) return;
        int cur = currentIndex();
        if (cur < 0 || cur >= exoPlayer.getMediaItemCount()
                || newCurrentIndex < 0 || newCurrentIndex >= newUris.size()) {
            setQueue(newUris, newTitles, Math.max(0, newCurrentIndex), position(), isPlaying(), false);
            return;
        }
        int oldCount = exoPlayer.getMediaItemCount();
        if (cur + 1 < oldCount) exoPlayer.removeMediaItems(cur + 1, oldCount);
        if (cur > 0) exoPlayer.removeMediaItems(0, cur);

        List<MediaItem> before = new ArrayList<>(newCurrentIndex);
        for (int i = 0; i < newCurrentIndex; i++) {
            String title = (newTitles != null && i < newTitles.size()) ? newTitles.get(i) : "";
            before.add(buildMediaItem(newUris.get(i), title));
        }
        if (!before.isEmpty()) exoPlayer.addMediaItems(0, before);

        List<MediaItem> after = new ArrayList<>(Math.max(0, newUris.size() - newCurrentIndex - 1));
        for (int i = newCurrentIndex + 1; i < newUris.size(); i++) {
            String title = (newTitles != null && i < newTitles.size()) ? newTitles.get(i) : "";
            after.add(buildMediaItem(newUris.get(i), title));
        }
        if (!after.isEmpty()) exoPlayer.addMediaItems(after);

        queueUris.clear();
        queueUris.addAll(newUris);
        prefetchNextReplayGain(newCurrentIndex);
    }

    public void switchToIndex(int index, boolean autoPlay) {
        if (exoPlayer == null || queueUris.isEmpty()) return;
        int clamped = GaplessQueuePolicy.clampIndex(index, queueUris.size());
        exoPlayer.seekTo(clamped, 0L);
        if (exoPlayer.getPlaybackState() == Player.STATE_IDLE || exoPlayer.getPlaybackState() == Player.STATE_ENDED) {
            exoPlayer.prepare();
        }
        if (autoPlay) {
            startFadeIn();
            exoPlayer.play();
        }
        applyReplayGainForUri(queueUris.get(clamped));
        prefetchNextReplayGain(clamped);
    }

    public boolean next() {
        int target = GaplessQueuePolicy.nextIndex(currentIndex(), queueUris.size(), repeatMode, false);
        if (target < 0) return false;
        switchToIndex(target, true);
        return true;
    }

    public boolean previous() {
        int target = GaplessQueuePolicy.prevIndex(currentIndex(), queueUris.size());
        if (target < 0) return false;
        switchToIndex(target, true);
        return true;
    }

    public void setRepeatMode(GaplessQueuePolicy.RepeatMode mode) {
        repeatMode = mode == null ? GaplessQueuePolicy.RepeatMode.NONE : mode;
        if (exoPlayer == null) return;
        if (repeatMode == GaplessQueuePolicy.RepeatMode.ONE) {
            exoPlayer.setRepeatMode(Player.REPEAT_MODE_ONE);
        } else if (repeatMode == GaplessQueuePolicy.RepeatMode.ALL) {
            exoPlayer.setRepeatMode(Player.REPEAT_MODE_ALL);
        } else {
            exoPlayer.setRepeatMode(Player.REPEAT_MODE_OFF);
        }
    }

    public void play() {
        if (exoPlayer == null) return;
        if (exoPlayer.getPlaybackState() == Player.STATE_ENDED) {
            exoPlayer.seekTo(0L);
        }
        if (exoPlayer.getPlaybackState() == Player.STATE_IDLE && exoPlayer.getMediaItemCount() > 0) {
            exoPlayer.prepare();
        }
        exoPlayer.play();
    }

    public void pause() {
        if (exoPlayer != null) exoPlayer.pause();
    }

    public void seekTo(long positionMs) {
        if (exoPlayer != null) exoPlayer.seekTo(Math.max(0L, positionMs));
    }

    public void setPlaybackSpeed(float speed) {
        if (exoPlayer != null) exoPlayer.setPlaybackSpeed(PlaybackQueue.clampSpeed(speed));
    }

    public void startFadeIn() {
        if (exoPlayer == null) return;
        if (fadeRunnable != null) main.removeCallbacks(fadeRunnable);
        exoPlayer.setVolume(0f);
        fadeRunnable = new Runnable() {
            private final long start = android.os.SystemClock.elapsedRealtime();
            @Override public void run() {
                if (exoPlayer == null) return;
                long elapsed = android.os.SystemClock.elapsedRealtime() - start;
                if (elapsed >= 220L) {
                    exoPlayer.setVolume(1f);
                    fadeRunnable = null;
                    return;
                }
                float gain = AudioDsp.crossfadeGains(elapsed / 220f).in;
                exoPlayer.setVolume(gain);
                main.postDelayed(this, 16L);
            }
        };
        main.post(fadeRunnable);
    }

    // ==================== DSP 与 ReplayGain ====================

    public void setDspState(boolean eqEnabled, boolean clipEnabled, boolean spectrumEnabled,
                            float[] gainsDb, float preampDb, float stereoWidth,
                            boolean loudnessEnabled, float reverbWet) {
        if (audioChain != null) {
            audioChain.setState(eqEnabled, clipEnabled, spectrumEnabled, gainsDb,
                    preampDb, stereoWidth, loudnessEnabled, reverbWet);
        }
    }

    public void setReplayGainConfig(int mode, float preampDb, boolean preventClipping) {
        this.replayGainMode = ReplayGainPolicy.clampMode(mode);
        this.replayGainPreampDb = ReplayGainPolicy.clampPreampDb(preampDb);
        this.replayGainPreventClipping = preventClipping;
        reapplyCurrentReplayGain();
    }

    public ReplayGainPolicy.Tag currentReplayGainTag() { return currentRgTag; }
    public float currentReplayGainDb() { return currentRgDb; }

    public String currentReplayGainSummary() {
        return ReplayGainPolicy.formatGainSummary(
                currentRgTag, replayGainMode, replayGainPreampDb, replayGainPreventClipping);
    }

    private void reapplyCurrentReplayGain() {
        String uri = currentUri();
        if (uri.isEmpty()) {
            currentRgTag = ReplayGainPolicy.Tag.EMPTY;
            currentRgDb = 0f;
            if (audioChain != null) audioChain.setReplayGainLinear(1f);
            notifyReplayGainUpdated();
            return;
        }
        applyReplayGainForUri(uri);
    }

    private void applyReplayGainForUri(String uri) {
        activeRgUri = uri == null ? "" : uri;
        if (activeRgUri.isEmpty() || replayGainMode == ReplayGainPolicy.MODE_OFF) {
            currentRgTag = rgCache.containsKey(activeRgUri) ? rgCache.get(activeRgUri) : ReplayGainPolicy.Tag.EMPTY;
            currentRgDb = 0f;
            if (audioChain != null) audioChain.setReplayGainLinear(1f);
            notifyReplayGainUpdated();
            return;
        }
        ReplayGainPolicy.Tag cached = rgCache.get(activeRgUri);
        if (cached != null) {
            applyResolvedReplayGain(cached);
            return;
        }
        // 未命中缓存前先回 1.0f 避免沿用上一首增益，同时后台快速读头解析
        if (audioChain != null) audioChain.setReplayGainLinear(1f);
        final String targetUri = activeRgUri;
        rgExecutor.execute(() -> {
            ReplayGainPolicy.Tag parsed = readReplayGainTag(targetUri);
            rgCache.put(targetUri, parsed);
            main.post(() -> {
                if (targetUri.equals(activeRgUri)) {
                    applyResolvedReplayGain(parsed);
                }
            });
        });
    }

    private void prefetchNextReplayGain(int currentIdx) {
        if (replayGainMode == ReplayGainPolicy.MODE_OFF || queueUris.isEmpty()) return;
        int nextIdx = GaplessQueuePolicy.nextIndex(currentIdx, queueUris.size(), repeatMode, true);
        if (nextIdx < 0 || nextIdx >= queueUris.size()) return;
        final String nextUri = queueUris.get(nextIdx);
        if (nextUri == null || nextUri.isEmpty() || rgCache.containsKey(nextUri)) return;
        rgExecutor.execute(() -> {
            if (!rgCache.containsKey(nextUri)) {
                rgCache.put(nextUri, readReplayGainTag(nextUri));
            }
        });
    }

    private void applyResolvedReplayGain(ReplayGainPolicy.Tag tag) {
        currentRgTag = tag == null ? ReplayGainPolicy.Tag.EMPTY : tag;
        float linear = ReplayGainPolicy.computeLinearGain(
                currentRgTag, replayGainMode, replayGainPreampDb, replayGainPreventClipping);
        currentRgDb = ReplayGainPolicy.effectiveGainDb(
                currentRgTag, replayGainMode, replayGainPreampDb, replayGainPreventClipping);
        if (audioChain != null) audioChain.setReplayGainLinear(linear);
        notifyReplayGainUpdated();
    }

    private void notifyReplayGainUpdated() {
        ReplayGainPolicy.Tag tag = currentRgTag;
        float db = currentRgDb;
        for (StateListener l : LISTENERS) l.onReplayGainUpdated(tag, db);
    }

    private ReplayGainPolicy.Tag readReplayGainTag(String rawUri) {
        if (rawUri == null || rawUri.isEmpty()) return ReplayGainPolicy.Tag.EMPTY;
        try {
            String baseUri = CueSheetParser.stripClipFragment(rawUri);
            Uri uri = Uri.parse(baseUri);
            String name = uri.getLastPathSegment();
            byte[] header = null;
            if ("file".equalsIgnoreCase(uri.getScheme())) {
                String path = uri.getPath();
                if (path != null) {
                    File f = new File(path);
                    if (f.isFile() && f.length() > 0) {
                        try (InputStream in = new FileInputStream(f)) {
                            header = readPrefix(in, ReplayGainPolicy.MAX_HEADER_SCAN_BYTES);
                        }
                    }
                }
            } else {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in != null) header = readPrefix(in, ReplayGainPolicy.MAX_HEADER_SCAN_BYTES);
                }
            }
            return ReplayGainPolicy.extractFromAudioBytes(header, name);
        } catch (Exception ignored) {
            return ReplayGainPolicy.Tag.EMPTY;
        }
    }

    private static byte[] readPrefix(InputStream in, int maxBytes) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 32768));
        byte[] buf = new byte[8192];
        int remaining = maxBytes;
        while (remaining > 0) {
            int n = in.read(buf, 0, Math.min(buf.length, remaining));
            if (n == -1) break;
            out.write(buf, 0, n);
            remaining -= n;
        }
        return out.toByteArray();
    }

    // ==================== 只读状态查询 ====================

    @UnstableApi public AudioProcessorChain audioChain() { return audioChain; }
    public boolean isPlaying() { return exoPlayer != null && exoPlayer.isPlaying(); }
    public boolean playWhenReady() { return exoPlayer != null && exoPlayer.getPlayWhenReady(); }
    public int playbackState() { return exoPlayer == null ? Player.STATE_IDLE : exoPlayer.getPlaybackState(); }
    public long position() { return exoPlayer == null ? 0L : Math.max(0L, exoPlayer.getCurrentPosition()); }
    public long duration() { return exoPlayer == null ? C.TIME_UNSET : exoPlayer.getDuration(); }
    public int mediaItemCount() { return exoPlayer == null ? 0 : exoPlayer.getMediaItemCount(); }

    public int currentIndex() {
        if (exoPlayer == null || queueUris.isEmpty()) return -1;
        int idx = exoPlayer.getCurrentMediaItemIndex();
        return idx >= 0 && idx < queueUris.size() ? idx : -1;
    }

    public String currentUri() {
        int idx = currentIndex();
        return idx >= 0 && idx < queueUris.size() ? queueUris.get(idx) : "";
    }

    public List<String> queueSnapshot() {
        return new ArrayList<>(queueUris);
    }

    public MediaMetadata currentMetadata() {
        return exoPlayer == null ? MediaMetadata.EMPTY : exoPlayer.getMediaMetadata();
    }

    public String audioFormatSummary() {
        if (exoPlayer == null) return "";
        Format fmt = exoPlayer.getAudioFormat();
        if (fmt == null) {
            for (Tracks.Group group : exoPlayer.getCurrentTracks().getGroups()) {
                if (group.getType() == C.TRACK_TYPE_AUDIO && group.length > 0 && group.isSelected()) {
                    fmt = group.getTrackFormat(0);
                    break;
                }
            }
        }
        if (fmt == null) return "";
        String codec = formatCodecName(fmt.sampleMimeType, fmt.codecs);
        List<String> parts = new ArrayList<>();
        boolean hiRes = fmt.sampleRate > 48000 || "FLAC".equals(codec) || "ALAC".equals(codec)
                || "WAV".equals(codec) || "DSD".equals(codec);
        if (hiRes) parts.add(fmt.sampleRate > 48000 ? "Hi-Res" : "无损");
        if (!codec.isEmpty()) parts.add(codec);
        if (fmt.sampleRate > 0) {
            if (fmt.sampleRate % 1000 == 0) parts.add((fmt.sampleRate / 1000) + "kHz");
            else parts.add(String.format(Locale.ROOT, "%.1fkHz", fmt.sampleRate / 1000f));
        }
        if (fmt.bitrate > 0) parts.add((fmt.bitrate / 1000) + "kbps");
        if (fmt.channelCount == 1) parts.add("单声道");
        else if (fmt.channelCount == 2) parts.add("立体声");
        else if (fmt.channelCount > 2) parts.add(fmt.channelCount + "声道");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private static MediaItem buildMediaItem(String uri, String title) {
        MediaMetadata.Builder mb = new MediaMetadata.Builder();
        if (title != null && !title.isEmpty()) mb.setTitle(title);
        CueSheetParser.ClipSpec clip = CueSheetParser.parseClipUri(uri);
        MediaItem.Builder item = new MediaItem.Builder()
                .setMediaId(uri)
                .setUri(Uri.parse(clip != null ? clip.baseUri : uri))
                .setMediaMetadata(mb.build());
        if (clip != null) {
            MediaItem.ClippingConfiguration.Builder cb = new MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clip.startMs);
            if (clip.endMs > clip.startMs) {
                cb.setEndPositionMs(clip.endMs);
            }
            item.setClippingConfiguration(cb.build());
        }
        return item.build();
    }

    private static String formatCodecName(String mime, String codecs) {
        String s = mime != null ? mime.toLowerCase(Locale.ROOT) : "";
        if (s.contains("flac")) return "FLAC";
        if (s.contains("alac")) return "ALAC";
        if (s.contains("opus")) return "OPUS";
        if (s.contains("vorbis")) return "OGG";
        if (s.contains("mpeg")) return "MP3";
        if (s.contains("mp4a") || s.contains("aac")) return "AAC";
        if (s.contains("raw") || s.contains("pcm")) return "WAV";
        if (s.contains("ac3")) return "AC3";
        if (s.contains("eac3")) return "E-AC3";
        if (codecs != null && !codecs.isEmpty()) return codecs.toUpperCase(Locale.ROOT);
        return "";
    }
}
