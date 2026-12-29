/**
 * 文件名：VideoPlaybackSnapshot.java
 * 所属模块：Android / 视频播放
 * 文件职责：在两页之间传递同片同会话的精确位置、播放意图与可重建的轨道选择。
 */
package org.openleaf.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import java.util.Map;
import java.util.UUID;
import org.openleaf.reader.core.VideoResumePolicy;
import org.openleaf.reader.core.VideoResumePolicy.Entry;

/** 只在主线程更新；跨页复制 Bundle，绝不把播放器或页面放进静态对象。 */
final class VideoPlaybackSnapshot {
    static final String EXTRA = "org.openleaf.reader.video.SESSION";
    final Uri uri;
    final String session, title, source;
    long position;
    boolean play, ended, hinted;
    float speed;
    int resize;
    String audio;
    Uri subtitle;
    // 文件提供器可能尚未返回。交接时保留最后一次选择，校验失败仍可恢复已生效的字幕。
    Uri pendingSubtitle;
    // 跨页后主片可能先于替换字幕就绪。旧字幕尚未绑定到新播放器，只作回退，不能算作当前文本轨。
    Uri fallbackSubtitle;
    // 冷启动历史要等真实时长才能判断；显式 0 不进入这一分支。
    long history;

    VideoPlaybackSnapshot(Context ctx, Uri uri, String title, String source, long explicitMs) {
        this.uri = uri;
        this.title = title;
        this.source = source;
        session = UUID.randomUUID().toString();
        Entry old = VideoResumePolicy.decode(prefs(ctx).getString(VideoResumePolicy.mediaKey(uri.toString()), null));
        speed = old == null ? 1 : old.speed;
        resize = old == null ? 0 : old.resizeMode;
        history = old == null ? 0 : old.positionMs;
        position = explicitMs;
        play = true;
    }

    private VideoPlaybackSnapshot(Bundle b) {
        uri = Uri.parse(b.getString("uri"));
        title = b.getString("title");
        source = b.getString("source");
        session = b.getString("session");
        position = b.getLong("ms");
        history = b.getLong("history");
        play = b.getBoolean("play");
        ended = b.getBoolean("ended");
        speed = b.getFloat("speed");
        resize = b.getInt("resize");
        audio = b.getString("audio");
        if (b.containsKey("caption")) subtitle = Uri.parse(b.getString("caption"));
        if (b.containsKey("pendingCaption")) pendingSubtitle = Uri.parse(b.getString("pendingCaption"));
        hinted = b.getBoolean("hinted");
    }

    static VideoPlaybackSnapshot read(Bundle b) {
        return b == null || b.getString("uri") == null || b.getString("session") == null
                ? null : new VideoPlaybackSnapshot(b);
    }

    boolean matches(VideoPlaybackSnapshot other) {
        return other != null && uri.equals(other.uri) && session.equals(other.session);
    }

    /** 交接只传上一次有效选择和待验证的请求，不传字幕字节，也不把临时无字幕当成用户移除。 */
    Uri lastSubtitle() {
        return subtitle != null ? subtitle : fallbackSubtitle;
    }

    Bundle bundle() {
        Bundle b = new Bundle();
        b.putString("uri", uri.toString());
        b.putString("title", title);
        b.putString("source", source);
        b.putString("session", session);
        b.putLong("ms", position);
        b.putLong("history", history);
        b.putBoolean("play", play);
        b.putBoolean("ended", ended);
        b.putFloat("speed", speed);
        b.putInt("resize", resize);
        b.putString("audio", audio);
        Uri confirmed = lastSubtitle();
        if (confirmed != null) b.putString("caption", confirmed.toString());
        if (pendingSubtitle != null) b.putString("pendingCaption", pendingSubtitle.toString());
        b.putBoolean("hinted", hinted);
        return b;
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(VideoResumePolicy.PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 只有离页和播完才走旧版 v1 历史策略，交接副本保留未经截断的毫秒位置。 */
    void persist(Context ctx, long duration) {
        if (position < 0 || duration <= 0) return;
        String key = VideoResumePolicy.mediaKey(uri.toString());
        long saved = ended ? 0 : VideoResumePolicy.positionToPersist(position, duration);
        Entry entry = new Entry(saved, System.currentTimeMillis(), speed, resize);
        SharedPreferences prefs = prefs(ctx);
        SharedPreferences.Editor editor = prefs.edit().putString(key, VideoResumePolicy.encode(entry));
        Map<String, Long> timestamps = VideoResumePolicy.validEntryTimestamps(prefs.getAll());
        // 只按视频断点数量淘汰，不能把同一偏好文件中的主题、阅读设置等业务键算进来。
        if (timestamps.size() >= VideoResumePolicy.MAX_ENTRIES) {
            timestamps.put(key, entry.updatedAtMs);
            for (String stale : VideoResumePolicy.keysToEvict(timestamps, VideoResumePolicy.MAX_ENTRIES)) editor.remove(stale);
        }
        editor.apply();
    }
}
