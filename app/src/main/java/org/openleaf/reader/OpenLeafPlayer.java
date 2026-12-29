package org.openleaf.reader;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.ByteArrayDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.audio.AudioOffloadSupport;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;
import androidx.media3.extractor.text.SubtitleExtractor;

import org.openleaf.reader.core.AudioDsp;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Media3 播放器门面（0.14.0 T02，数据 / 播放控制层，不含 UI 布局）。
 *
 * <p>三处 Activity 只依赖本类的 setMediaItem / play / pause / seekTo / 监听回调，
 * 不直接触碰 ExoPlayer API。队列、shuffle、LRC、SP 进度仍由 Activity 负责；
 * 音频焦点 / becoming-noisy 沿用 0.13.0 Activity 原逻辑（封装只暴露 setVolume 供 ducking），
 * 避免 ExoPlayer 内部焦点处理与既有回调双重管理造成行为漂移。</p>
 */
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public final class OpenLeafPlayer {
    /** debug-only 播放状态日志 tag；所有日志由 debugLog 守卫。 */
    private static final String TAG = "OL-PlaybackState";
    /** debuggable 包才输出日志；构造器由 Context 的 FLAG_DEBUGGABLE 计算一次。 */
    private final boolean debugLog;
    /** 仅用于 debug 日志的 setMediaItem 重绑序号（非 debuggable 下不递增、不打日志）。 */
    private int debugMediaItemSeq;
    /** 与 §5.4 对齐；异常 reason 使用 §6.4 固定短串。 */
    public interface Listener {
        void onPrepared();
        void onCompletion();
        void onError(String reason);
        void onTracksChanged();
        default void onIsPlayingChanged(boolean playing) { }
        default void onPositionDiscontinuity() { }
    }

    private final ExoPlayer player;
    private final Context appContext;
    /** 阶段 2-A 音效链；null 表示未启用（老构造路径，零回归）。 */
    private final AudioProcessorChain audioChain;
    private final Handler fadeHandler = new Handler(Looper.getMainLooper());
    private Runnable fadeRunnable;
    private Listener listener;
    private VideoSubtitle subtitle;
    private boolean preparedNotified, endedNotified;

    /** 原构造路径：无音效链，行为与 0.31.0 逐字一致。 */
    public OpenLeafPlayer(Context context) { this(context, null); }

    /**
     * 阶段 2-A：chain 非 null 时注入自定义 AudioSink（带 EQ/限幅/频谱处理器），
     * 并显式关闭 audio offload —— 否则 processor 会被静默绕过、开关无效且无报错。
     */
    @UnstableApi public OpenLeafPlayer(Context context, AudioProcessorChain chain) {
        appContext = context.getApplicationContext();
        this.debugLog = (context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        this.audioChain = chain;
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();
        ExoPlayer.Builder builder;
        if (chain == null) {
            builder = new ExoPlayer.Builder(context.getApplicationContext());
        } else {
            DefaultAudioSink sink = new DefaultAudioSink.Builder()
                    .setAudioProcessors(new androidx.media3.common.audio.AudioProcessor[]{chain})
                    .setAudioOffloadSupportProvider((format, attrs) -> AudioOffloadSupport.DEFAULT_UNSUPPORTED)
                    .build();
            DefaultRenderersFactory rf = new DefaultRenderersFactory(context.getApplicationContext()) {
                @Override protected AudioSink buildAudioSink(Context c, boolean floatOutput, boolean hwAc3) {
                    return sink;
                }
            };
            builder = new ExoPlayer.Builder(context.getApplicationContext(), rf);
        }
        player = builder
                .setAudioAttributes(attributes, false) // 焦点仍由 Activity 端原逻辑管理
                .setHandleAudioBecomingNoisy(false)
                .build();
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY && !preparedNotified) {
                    preparedNotified = true;
                    if (listener != null) listener.onPrepared();
                } else if (state == Player.STATE_ENDED && !endedNotified) {
                    endedNotified = true;
                    if (listener != null) listener.onCompletion();
                }
            }

            @Override public void onIsPlayingChanged(boolean isPlaying) {
                if (listener != null) listener.onIsPlayingChanged(isPlaying);
            }

            @Override public void onPositionDiscontinuity(Player.PositionInfo oldPosition,
                                                          Player.PositionInfo newPosition, int reason) {
                if (audioChain != null) audioChain.clearSpectrum();
                if (listener != null) listener.onPositionDiscontinuity();
            }

            @Override public void onPlayerError(PlaybackException error) {
                if (listener != null) {
                    listener.onError("未知错误（" + error.getClass().getSimpleName() + "）");
                }
            }

            @Override public void onTracksChanged(Tracks tracks) {
                if (listener != null) listener.onTracksChanged();
            }
        });
        if (debugLog) android.util.Log.d(TAG, "construct chain=" + (chain != null));
    }

    /** 供后续 media3 MediaSession（T03）绑定；T02 不建会话、不新增组件。 */
    public ExoPlayer underlying() { return player; }

    /** 音效链（未启用时为 null）；仅音频播放器 Activity 使用。 */
    @UnstableApi public AudioProcessorChain audioChain() { return audioChain; }

    public void setListener(Listener l) { listener = l; }

    /** 下次装载只使用已成功读取的字幕。移除或读取失败时传空，释放上次读取的内容。 */
    void setSubtitle(VideoSubtitle value) {
        subtitle = value;
    }

    /** 装载媒体并立即 prepare；重复调用会替换当前 item（Activity 切歌走 release + 重建）。 */
    public void setMediaItem(Uri uri, String mime) {
        setMediaItem(uri, mime, C.TIME_UNSET);
    }

    /** 重新准备视频时直接从指定毫秒位置开始，避免先播片头再定位。 */
    public void setMediaItem(Uri uri, String mime, long startPositionMs) {
        if (uri == null) throw new IllegalArgumentException("uri 不能为空");
        if (debugLog) {
            // 隐私：只打 URI 最后一段（文件名/文档 id），绝不打完整 content:// 或文件路径
            String safeUri = uri.getLastPathSegment();
            if (safeUri == null || safeUri.isEmpty()) safeUri = "<uri>";
            android.util.Log.d(TAG, "setMediaItem seq=" + ++debugMediaItemSeq + " uri=" + safeUri + " mime=" + mime);
        }
        MediaItem.Builder builder = new MediaItem.Builder().setUri(uri);
        if (mime != null && !mime.isEmpty()) builder.setMimeType(mime);
        preparedNotified = false;
        endedNotified = false;
        if (subtitle == null) player.setMediaItem(builder.build(), startPositionMs);
        else player.setMediaSource(withSubtitle(builder.build(), subtitle), startPositionMs);
        player.prepare();
    }

    /**
     * Media3 默认按主片起点延迟加载外挂字幕。起点晚于最后一条字幕时，首次提取
     * 没有输出样本，向前回看仍可能无字幕。让独立的 SRT/VTT 源从文件头准备索引，
     * 主片仍按原位置装载一次；普通跳转不重开主片，也不改变无字幕视频或音频的路径。
     */
    private MediaSource withSubtitle(MediaItem video, VideoSubtitle caption) {
        Format format = new Format.Builder().setSampleMimeType(caption.mime())
                .setLanguage("zh").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build();
        // 合并源会等待字幕准备。即使重新定位，也只读本次拿到的字节，不再向提供器发起请求。
        var captions = new ProgressiveMediaSource.Factory(() -> new ByteArrayDataSource(caption.bytes()),
                () -> new Extractor[]{new SubtitleExtractor(new DefaultSubtitleParserFactory().create(format), format)})
                .createMediaSource(MediaItem.fromUri(caption.uri()));
        var picture = new DefaultMediaSourceFactory(appContext).createMediaSource(video);
        return new MergingMediaSource(picture, captions);
    }

    public void play() { player.play(); }
    public void pause() { player.pause(); }
    public void seekTo(long ms) { player.seekTo(ms); }
    public long duration() { return player.getDuration(); }
    public long position() { return player.getCurrentPosition(); }
    public boolean isPlaying() { return player.isPlaying(); }
    boolean wantsPlayback() { return player.getPlayWhenReady(); }
    public void setVolume(float volume) { player.setVolume(volume); }
    /** 0.43.0 播放倍速：ExoPlayer 的 PlaybackParameters 倍速，切歌重建后需由调用方重施。 */
    public void setPlaybackSpeed(float speed) { player.setPlaybackSpeed(speed); }

    /** 以 AudioDsp.GainRamp 逐帧提升音量（250ms），对齐 0.13.0 切歌淡入口径。 */
    public void startFadeIn() {
        fadeHandler.removeCallbacks(fadeRunnable);
        final AudioDsp.GainRamp ramp = new AudioDsp.GainRamp(250, 44100);
        ramp.setTarget(1f);
        player.setVolume(0f);
        fadeRunnable = new Runnable() {
            @Override public void run() {
                if (!isPlaying()) return;
                float gain = ramp.next();
                player.setVolume(gain);
                if (gain < 1f) fadeHandler.postDelayed(this, 16);
            }
        };
        fadeHandler.post(fadeRunnable);
    }

    static final class AudioTrack {
        final androidx.media3.common.TrackGroup group;
        final int index;
        final String label;
        final boolean selected, supported;
        AudioTrack(Tracks.Group group, int index, String label) {
            this.group=group.getMediaTrackGroup(); this.index=index; this.label=label;
            selected=group.isTrackSelected(index); supported=group.isTrackSupported(index);
        }
    }

    @UnstableApi List<AudioTrack> audioTracks() {
        List<AudioTrack> result = new ArrayList<>();
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int i=0;i<group.length;i++) {
                var format=group.getTrackFormat(i);
                String label=format.label;
                if(label==null||label.isEmpty())label=format.language;
                result.add(new AudioTrack(group,i,label==null||label.isEmpty()?"音轨 "+(result.size()+1):label));
            }
        }
        return result;
    }

    @UnstableApi boolean selectAudioTrack(AudioTrack choice) {
        for(AudioTrack current:audioTracks()) {
            if(current.index==choice.index&&current.group.equals(choice.group)&&current.supported) {
                player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                        .setOverrideForType(new TrackSelectionOverride(current.group,current.index)).build());
                return true;
            }
        }
        return false;
    }

    /** 0.68.0 音频解码规格摘要（如 "Hi-Res · FLAC · 96kHz · 1411kbps"），用于播放器音质徽章。 */
    @UnstableApi public String audioFormatSummary() {
        androidx.media3.common.Format fmt = player.getAudioFormat();
        if (fmt == null) {
            for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
                if (group.getType() == C.TRACK_TYPE_AUDIO && group.length > 0 && group.isSelected()) {
                    fmt = group.getTrackFormat(0);
                    break;
                }
            }
        }
        if (fmt == null) return "";
        String codec = formatCodecName(fmt.sampleMimeType, fmt.codecs);
        List<String> parts = new ArrayList<>();
        boolean hiRes = fmt.sampleRate > 48000 || "FLAC".equals(codec) || "ALAC".equals(codec) || "WAV".equals(codec) || "DSD".equals(codec);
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

    /** 释放播放器与淡入回调；调用后本实例不可再用。 */
    public void release() {
        if (debugLog) android.util.Log.d(TAG, "release");
        fadeHandler.removeCallbacks(fadeRunnable);
        fadeRunnable = null;
        subtitle = null;
        listener = null;
        player.release();
    }
}
