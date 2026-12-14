package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** The picker grants folder access; queue mutation only happens after confirmation. */
final class LocalPlaylistImport {
    static final int REQUEST = 1004;
    private final Activity host;
    private final Consumer<List<String>> append;
    private boolean busy;

    LocalPlaylistImport(Activity host, Consumer<List<String>> append) {
        this.host = host;
        this.append = append;
    }

    void pick() {
        if (busy) { notice("正在读取播放列表，请稍候"); return; }
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { host.startActivityForResult(picker, REQUEST); }
        catch (android.content.ActivityNotFoundException unavailable) { notice("此设备没有系统文件夹选择器"); }
    }

    void choose(Uri tree) {
        work(() -> {
            LocalPlaylistFiles files = new LocalPlaylistFiles(host.getContentResolver(), tree);
            Map<String, Uri> options = files.playlists();
            String[] names = options.keySet().toArray(new String[0]);
            return () -> {
                if (names.length == 0) { notice("没有找到清单。请选择 M3U 或 M3U8 文件所在的本地文件夹。"); return; }
                new AlertDialog.Builder(host).setTitle("选择本地播放列表")
                        .setItems(names, (d, i) -> read(tree, files, options.get(names[i])))
                        .setNegativeButton("取消", null).show();
            };
        });
    }

    private void read(Uri tree, LocalPlaylistFiles files, Uri file) {
        work(() -> {
            LocalPlaylistFiles.Result result = files.read(file);
            String summary = "找到 " + result.uris.size() + " 首，缺失 " + result.missing + " 项，跳过 "
                    + result.skipped + " 项（不支持的路径、格式或超出上限）。保留清单顺序及重复曲目。";
            return () -> {
                if (result.uris.isEmpty()) { notice(summary); return; }
                new AlertDialog.Builder(host).setTitle("追加到队列？").setMessage(summary)
                        .setNegativeButton("取消", null).setPositiveButton("追加", (d, w) -> {
                            try { host.getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
                            catch (SecurityException failure) { notice("无法保留文件夹访问权限，队列未变更"); return; }
                            append.accept(result.uris);
                        }).show();
            };
        });
    }

    private void notice(String message) {
        new AlertDialog.Builder(host).setTitle("导入播放列表").setMessage(message)
                .setPositiveButton("关闭", null).show();
    }

    private interface Work { Runnable run() throws IOException; }

    private void work(Work action) {
        if (busy) return;
        busy = true;
        new Thread(() -> {
            Runnable result;
            try { result = action.run(); }
            catch (IOException error) { result = () -> notice(error.getMessage()); }
            catch (RuntimeException error) { result = () -> notice("无法读取授权目录或清单，队列未变更"); }
            final Runnable deliver = result;
            host.runOnUiThread(() -> {
                busy = false;
                if (!host.isFinishing() && !host.isDestroyed()) deliver.run();
            });
        }, "local-playlist").start();
    }
}
