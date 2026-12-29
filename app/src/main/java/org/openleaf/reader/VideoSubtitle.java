/**
 * 文件名：VideoSubtitle.java
 * 所属模块：Android / 视频播放
 * 文件职责：在工作线程一次读取外挂字幕，供当前播放器直接解码，避免二次打开云端文档。
 */
package org.openleaf.reader;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.OpenableColumns;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;
import androidx.media3.extractor.text.SubtitleParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;

/** 字节只属于本次装载，不写入跨页快照；重新进入时仍须检查文档读取权限。 */
@UnstableApi
record VideoSubtitle(Uri uri, String mime, byte[] bytes) {
    // 系统选择器允许选择任意文件，且云端文档不一定给出长度，不能无界读入内存。
    private static final int MAX_BYTES = 8 * 1024 * 1024;

    /** 空文件、无法解析、没有可显示内容或授权失效时返回空，超限单独向用户说明原因。 */
    static VideoSubtitle read(ContentResolver resolver, Uri uri, CancellationSignal signal) {
        try {
            signal.throwIfCanceled();
            String mime = typeOf(uri.getLastPathSegment());
            if (mime == null) {
                mime = resolver.getType(uri);
                if (!MimeTypes.APPLICATION_SUBRIP.equals(mime) && !MimeTypes.TEXT_VTT.equals(mime)) {
                    try (var cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                            null, null, null, signal)) {
                        if (cursor == null || !cursor.moveToFirst()) return null;
                        mime = typeOf(cursor.getString(0));
                    }
                }
            }
            if (mime == null) return null;
            try (var file = resolver.openAssetFileDescriptor(uri, "r", signal)) {
                if (file == null) return null;
                if (file.getLength() > MAX_BYTES) return new VideoSubtitle(uri, mime, null);
                try (var input = file.createInputStream()) {
                    var data = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    while (true) {
                        signal.throwIfCanceled();
                        int count = input.read(buffer);
                        if (count == -1) break;
                        if (count > MAX_BYTES - data.size()) return new VideoSubtitle(uri, mime, null);
                        data.write(buffer, 0, count);
                    }
                    if (data.size() == 0) return null;
                    signal.throwIfCanceled();
                    VideoSubtitle candidate = new VideoSubtitle(uri, mime, data.toByteArray());
                    return candidate.hasTextCue(signal) ? candidate : null;
                }
            }
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    /**
     * 先在读取线程用播放端的解析器检查整份文件，再允许替换旧轨。损坏的 VTT 可能抛异常，
     * SRT 则可能跳过全部坏行；两者都走读取失败的回退。不能只看当前播放位置是否有字幕。
     */
    private boolean hasTextCue(CancellationSignal signal) {
        Format format = new Format.Builder().setSampleMimeType(mime).build();
        var parser = new DefaultSubtitleParserFactory().create(format);
        boolean[] found = {false};
        parser.parse(bytes, SubtitleParser.OutputOptions.allCues(), group -> {
            signal.throwIfCanceled();
            if (found[0] || (group.durationUs != C.TIME_UNSET && group.durationUs <= 0)) return;
            for (var cue : group.cues) {
                if (cue.text != null && !cue.text.toString().isBlank()) {
                    found[0] = true;
                    break;
                }
            }
        });
        return found[0];
    }

    private static String typeOf(String name) {
        if (name == null) return null;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".srt")) return MimeTypes.APPLICATION_SUBRIP;
        if (lower.endsWith(".vtt")) return MimeTypes.TEXT_VTT;
        return null;
    }
}
