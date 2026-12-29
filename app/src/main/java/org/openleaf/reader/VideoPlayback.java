/**
 * 文件名：VideoPlayback.java
 * 所属模块：Android / 视频播放
 * 文件职责：管理单个页面的播放意图、装载、音轨匹配和字幕重绑；两页共用同一套规则。
 */
package org.openleaf.reader;

import android.app.Activity;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import androidx.media3.common.C;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.source.MediaLoadData;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.concurrent.CompletableFuture;
import org.openleaf.reader.core.VideoGesturePolicy;
import org.openleaf.reader.core.VideoViewportPolicy;

/** 每个实例只绑定一段视频；离页销毁后异步回调一律失效。 */
@UnstableApi
final class VideoPlayback implements Player.Listener, AnalyticsListener {
    final VideoPlaybackSnapshot state;
    final OpenLeafPlayer player;
    final VideoControlsView view;
    private final Activity owner;
    private final Runnable changed;
    private boolean started, loaded, released, ready, failed;
    // 仅显式重试可恢复故障前的播放意图，离页快照仍按失败态暂停。
    private boolean playOnRetry;
    // 本地字幕通常立即读完，合并装载一次。超过这个窗口则先让主片独立就绪。
    private static final long CAPTION_GRACE_MS = 350;
    private final Handler main = new Handler(Looper.getMainLooper());
    private CancellationSignal captionRead;
    // 手势期间暂存本次读取结果（包括失败），不能重绑媒体源或覆盖当前操作提示。
    private Runnable afterInteraction;
    private final Runnable startPicture = () -> load(null);
    private String pendingAudio;
    private IOException captionLoadError;

    VideoPlayback(Activity owner, VideoControlsView view, VideoPlaybackSnapshot state, Runnable changed) {
        this.owner = owner;
        this.state = state;
        this.view = view;
        this.changed = changed;
        player = new OpenLeafPlayer(owner);
        player.underlying().addListener(this);
        player.underlying().addAnalyticsListener(this);
        view.bind(this);
    }

    void start(boolean foreground) {
        started = foreground;
        // 旧页释放后其异步回调会失效，新页负责重新检查尚未生效的最后一次选择。
        Uri previous = state.lastSubtitle();
        Uri caption = state.pendingSubtitle != null ? state.pendingSubtitle : previous;
        if (caption == null) {
            load(null);
            return;
        }
        // 跨页或重试时原轨尚未绑定。即使正在重读原字幕，也要保留它的地址：
        // 此时用户可能改选另一份文件。只有实际失败或取消时，才能判断要不要回退。
        state.fallbackSubtitle = previous;
        state.subtitle = null;
        // 重试时不能从故障播放器读取旧意图。检查期间也允许用户取消起播。
        loaded = ready = failed = false;
        attach(caption, true);
        update();
    }

    private void load(VideoSubtitle caption) {
        ready = failed = false;
        captionLoadError = null;
        state.subtitle = caption == null ? null : caption.uri();
        if (caption != null) state.fallbackSubtitle = null;
        pendingAudio = state.audio;
        player.setSubtitle(caption);
        player.setPlaybackSpeed(state.speed);
        loaded = true;
        try {
            // 初始定位随装载一起提交；准备完成时不可再无条件 play()。
            player.setMediaItem(state.uri, null, state.position < 0 ? C.TIME_UNSET : state.position);
            if (started && state.play && !state.ended) player.play();
            else player.pause();
        } catch (RuntimeException e) {
            showFailure("视频无法打开，点中间重试");
        }
        update();
    }

    boolean playingIntent() {
        return !state.ended && !failed && (loaded && started ? player.wantsPlayback() : state.play);
    }

    boolean canSeek() {
        Player p = player.underlying();
        return loaded && !failed && VideoViewportPolicy.canSeek(p.getDuration(),
                p.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM), p.isCurrentMediaItemSeekable());
    }

    void seek(long ms) {
        if (!canSeek()) return;
        state.ended = false;
        // 重绑字幕后，时间轴可能先于第一帧可用。此时定位失败不会经历 READY，
        // 快照也就不能从播放器采样；先记住本次有效目标，重试时不能退回重绑前的位置。
        state.position = Math.max(0, Math.min(ms, player.duration()));
        player.seekTo(state.position);
        update();
    }

    void toggle() {
        if (failed) {
            state.play = playOnRetry;
            start(started);
        } else if (state.ended) {
            state.ended = false;
            state.position = 0;
            state.play = true;
            if (canSeek()) { seek(0); player.play(); }
            else start(started);
        } else {
            state.play = !playingIntent();
            if (loaded && state.play && started) player.play();
            else player.pause();
        }
        update();
    }

    void speed(float value) {
        state.speed = VideoGesturePolicy.sanitizeSpeed(value);
        player.setPlaybackSpeed(state.speed);
        update();
    }

    /** 只在进入前台时消费装载/交接的播放意图；普通离页清除该意图。 */
    void foreground(boolean value, boolean retainIntent) {
        if (released || started == value) return;
        if (!value) {
            snapshot();
            if (!retainIntent) state.play = false;
            if (ready) state.persist(owner, player.duration());
            started = false;
            player.pause();
            view.interrupt();
        } else {
            started = true;
            if (loaded && state.play && !state.ended && !failed) player.play();
        }
        update();
    }

    VideoPlaybackSnapshot snapshot() {
        if (released) return state;
        if (started && loaded) state.play = playingIntent();
        if (ready) {
            state.position = Math.max(0, player.position());
            if (pendingAudio == null) for (var track : player.audioTracks()) {
                if (track.selected) state.audio = audioKey(track);
            }
        }
        return state;
    }

    private void showFailure(String message) {
        playOnRetry = state.play;
        state.play = false;
        failed = true;
        view.message(message);
        view.show(true);
    }

    /** 加载器也会报告可自动重试的异常。只记录本次外挂字幕的异常，等播放器确认失败后再处理。 */
    @Override public void onLoadError(EventTime time, LoadEventInfo info, MediaLoadData data,
                                      IOException error, boolean canceled) {
        if (!released && state.subtitle != null && state.subtitle.equals(info.dataSpec.uri)) {
            captionLoadError = error;
        }
    }

    /** 用同一异常链或文本渲染器定位字幕故障，主片断网、文件失效和视频解码错误均保留字幕。 */
    private boolean captionFailed(PlaybackException error) {
        if (state.subtitle == null) return false;
        if (error instanceof ExoPlaybackException ex && ex.type == ExoPlaybackException.TYPE_RENDERER
                && ex.rendererFormat != null && MimeTypes.isText(ex.rendererFormat.sampleMimeType)) return true;
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause == captionLoadError) return true;
        }
        return false;
    }

    /** 暂停与手动收起可能发生在同一轮主线程事件内。必须在单项通知时就记下显隐版本，
     * 等到批量 onEvents 再取版本，用户刚做的收起操作就会被当作暂停前的旧状态。 */
    @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
        if (!released && loaded && started && !playWhenReady) view.revealPaused();
    }

    @Override public void onEvents(Player p, Player.Events events) {
        if (released || !loaded) return;
        // PlayerView 自行渲染字幕。单纯换句不重绘控制栏；同批的就绪、暂停或错误仍须处理。
        if (events.size() == 1 && events.contains(Player.EVENT_CUES)) return;
        if (p.getPlayerError() != null && !failed) {
            // 标记失败后 playingIntent() 会返回 false。先保留实际意图和最后一次定位；
            // 若尚未就绪，snapshot 不会用播放器的占位 0 覆盖初始位置或历史断点。
            snapshot();
            if (captionFailed(p.getPlayerError())) {
                // 字幕流即使能打开也可能解码失败；只允许一次去字幕回退。
                view.message("字幕不可用，已恢复原视频");
                load(null);
                return;
            }
            showFailure("播放失败，点中间重试");
        }
        if (p.getPlaybackState() == Player.STATE_READY && !ready) {
            ready = true;
            if (state.position < 0) {
                long resume = VideoViewportPolicy.start(state.position, state.history, p.getDuration());
                state.position = 0;
                if (resume > 0 && canSeek()) {
                    player.seekTo(resume);
                    view.message("已续播至 " + VideoGesturePolicy.formatTimeMs(resume));
                }
            }
        }
        if (ready && pendingAudio != null && !p.getCurrentTracks().getGroups().isEmpty()) restoreAudio();
        // 共享门面每次装载只报一次完成；以实际状态捕获每一次重播结束。
        if (p.getPlaybackState() == Player.STATE_ENDED && events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) {
            state.ended = true;
            state.play = false;
            player.pause();
            snapshot().persist(owner, p.getDuration());
            view.show(true);
        }
        update();
        // 暂停定位后没有连续进度刷新，等新画面真正交给表面时再更新控件颜色。
        if (events.contains(Player.EVENT_RENDERED_FIRST_FRAME)) view.requestFrameColor();
    }

    private void update() {
        view.refresh(ready, failed, started);
        changed.run();
    }
    /** 不跨播放器持有 TrackGroup，使用片内标识和语言避免多音轨同名误选。 */
    private String audioKey(OpenLeafPlayer.AudioTrack t) {
        var f = t.group.getFormat(t.index);
        // Media3 合并外挂字幕时，MergingMediaPeriod 给主片的组与格式 ID 各加一层
        // “0:”。只消去合并引入的这一层，保留原片 ID，区分同语言、同名的音轨。
        String group = t.group.id == null ? "" : t.group.id;
        String format = f.id == null ? "" : f.id;
        if (state.subtitle != null && group.startsWith("0:") && format.startsWith("0:")) {
            group = group.substring(2);
            format = format.substring(2);
        }
        return group + ":" + t.index + ":" + format + ":" + f.language + ":" + t.label;
    }

    private void restoreAudio() {
        String key = pendingAudio;
        pendingAudio = null;
        for (var t : player.audioTracks()) {
            if (key.equals(audioKey(t)) && (t.selected || player.selectAudioTrack(t))) return;
        }
        state.audio = null;
        view.message("原音轨不可用，已使用默认音轨");
    }

    void select(OpenLeafPlayer.AudioTrack track) {
        if (player.selectAudioTrack(track)) state.audio = audioKey(track);
        else view.message("音轨已变化，请重新选择");
    }

    /** 交接和显式选字幕共用读取流程。用户主动选择时原片继续播放，交接时只短暂等待。 */
    void attach(Uri uri, boolean initial) {
        cancelCaptionRead();
        state.pendingSubtitle = uri;
        if (uri == null) {
            // 主动移除与取消一次替换不同，下一次跨页也不能再带回原字幕。
            state.fallbackSubtitle = null;
            if (!loaded || state.subtitle != null) {
                snapshot();
                load(null);
            }
            return;
        }
        CancellationSignal read = new CancellationSignal();
        captionRead = read;
        if (!loaded) main.postDelayed(startPicture, CAPTION_GRACE_MS);
        // 后台操作只持有应用级 resolver 和弱引用；即使提供器不理会取消，也不能留住已退出的页面。
        var resolver = owner.getApplicationContext().getContentResolver();
        var session = new WeakReference<>(this);
        CompletableFuture.supplyAsync(() -> VideoSubtitle.read(resolver, uri, read))
                .thenAcceptAsync(caption -> {
                    VideoPlayback current = session.get();
                    if (current == null || current.captionRead != read) return;
                    current.finishCaptionRead(caption, initial);
                }, main::post);
    }

    private void cancelCaptionRead() {
        main.removeCallbacks(startPicture);
        afterInteraction = null;
        if (captionRead != null) captionRead.cancel();
        captionRead = null;
    }

    /** 面板打开期间读取可能已经完成；迟到的取消操作不能移除已经生效的字幕。 */
    void cancelPendingSubtitle() {
        if (captionRead == null && afterInteraction == null) return;
        cancelCaptionRead();
        restorePreviousSubtitle();
    }

    /** 同页替换时旧轨仍在播放，无需重绑。跨页后按原授权重新读取，恢复时再采样最新播放位置。 */
    private void restorePreviousSubtitle() {
        Uri requested = state.pendingSubtitle;
        state.pendingSubtitle = null;
        Uri previous = state.fallbackSubtitle;
        // 原字幕本身失效或被取消时停止，避免反复访问同一个不可用的文档。
        if (previous != null && !previous.equals(requested)) {
            attach(previous, true);
        } else {
            state.fallbackSubtitle = null;
            if (!loaded) load(null);
        }
    }

    /** 重绑会短暂禁用时间轴并重新应用常规倍速，既可能中断拖动，也可能提前结束长按加速。 */
    private void finishCaptionRead(VideoSubtitle caption, boolean initial) {
        main.removeCallbacks(startPicture);
        captionRead = null;
        // 首次打开时还没有可被打断的播放，不能让按住空白画面推迟主片启动。
        if (loaded && view.interacting()) {
            afterInteraction = () -> applyCaption(caption, initial);
            return;
        }
        applyCaption(caption, initial);
    }

    /** 松手、取消和失焦共用此出口。先消费再重绑，避免播放器回调再次应用同一份字幕。 */
    void interactionFinished() {
        Runnable pending = afterInteraction;
        afterInteraction = null;
        if (pending != null) pending.run();
    }

    /** 字幕晚到时以当前主片为准，不能让旧的入场快照覆盖等待期间的拖动、暂停或音轨。 */
    private void applyCaption(VideoSubtitle caption, boolean initial) {
        if (caption == null || caption.bytes() == null) {
            view.message(caption == null ? "字幕无法读取或没有有效内容，请重新选择 SRT 或 VTT" : "字幕超过 8 MiB，请选择较小的文件");
            restorePreviousSubtitle();
            return;
        }
        // 主片在等待期间已经报错，保留用户选择供显式重试，不能因字幕返回自动重试。
        if (failed) return;
        state.pendingSubtitle = null;
        if (loaded) snapshot();
        load(caption);
        if (!initial) view.message("已加载字幕");
    }

    void release(boolean persist) {
        if (released) return;
        if (persist && ready) snapshot().persist(owner, player.duration());
        released = true;
        cancelCaptionRead();
        player.underlying().removeListener(this);
        player.underlying().removeAnalyticsListener(this);
        view.unbind();
        player.release();
    }
}
