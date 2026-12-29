package org.openleaf.reader;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.OperationCanceledException;
import org.openleaf.reader.core.DropBatch;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

/** One process-local picker import, retained across Activity recreation. UI fields are main-thread only. */
final class PickerImport {
    private static final int MAX_FILES = DropBatch.MAX_DROPPED_URIS;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** 目录自动扫描和拖入文件都要避让同一批手动导入。任务结束后立即释放，不等用户关闭回执。 */
    static volatile PickerImport active;
    final int total;
    private final int overflow;
    private final CancellationSignal signal = new CancellationSignal();
    private final Context app;
    Runnable listener;
    int item, added, duplicates, failed;
    boolean stopping, done;
    String name = "", errors = "";
    BookStore.ImportPhase phase;
    long bytes, size;
    /** 仅主线程读写，页面重建时沿用同一请求，已处理的请求不能影响下一份 ZIP。 */
    ChoiceRequest choice;

    /** 图片 ZIP 同时可能表示“整本含章节”或“多个子目录作品”时，暂停后台复制等待用户选择。 */
    static final class ChoiceRequest {
        final String title;
        final List<String> folders;
        private final CountDownLatch done = new CountDownLatch(1);
        private boolean combine;
        ChoiceRequest(String title, List<String> folders) {
            this.title = title;
            this.folders = folders;
        }
    }

    /** 按选择顺序统计所有不同文档，先去重再限量。只有多选列表没有文档时才采用单选地址。 */
    static List<Uri> selectedUris(Intent data) {
        LinkedHashSet<Uri> selected = new LinkedHashSet<>();
        ClipData clips = data.getClipData();
        if (clips != null) {
            for (int i = 0; i < clips.getItemCount(); i++) {
                Uri uri = clips.getItemAt(i).getUri();
                if (isDocument(uri)) selected.add(uri);
            }
        }
        if (selected.isEmpty() && isDocument(data.getData())) {
            selected.add(data.getData());
        }
        return new ArrayList<>(selected);
    }

    private static boolean isDocument(Uri uri) {
        return uri != null && "content".equals(uri.getScheme()) && uri.getAuthority() != null;
    }

    /** 不把 URI 或授权标志转发给书架。最多 20 个大合集的错误明细可能超过 Binder 限制，统计始终完整。 */
    Intent receipt() {
        if (!done) throw new IllegalStateException("文件导入仍在进行");
        String details = errors;
        if (details.length() > 32768) {
            int end = details.lastIndexOf('\n', 32768);
            details = details.substring(0, end > 0 ? end : 32768) + "\n…其余失败明细已省略";
        }
        return new Intent().putExtra("added", added).putExtra("duplicates", duplicates)
                .putExtra("failed", failed).putExtra("stopped", stopping).putExtra("errors", details)
                .putExtra("overflow", overflow);
    }

    /** 两种书架使用同一份按书计数的回执；停止时仍显示已经提交的部分。 */
    static String summary(Intent receipt) {
        int overflow = receipt.getIntExtra("overflow", 0);
        return (receipt.getBooleanExtra("stopped", false) ? "已停止 · " : "")
                + "已添加 " + receipt.getIntExtra("added", 0) + " 本，跳过重复 "
                + receipt.getIntExtra("duplicates", 0) + " 本，失败 " + receipt.getIntExtra("failed", 0) + " 本"
                + (overflow == 0 ? "" : "\n单次最多 " + MAX_FILES + " 个文件，另有 " + overflow + " 个未处理，请分批重选。");
    }

    /** 模式只跟随这批系统选择结果；扫描、普通导入和后续批次不会继承转换意图。 */
    enum Mode { BOOKS, IMAGE_FOLDERS, EPUB_COMIC, PDF_COMIC }

    PickerImport(Context context, List<Uri> selected) {
        this(context, selected, Mode.BOOKS);
    }

    /** 分册只跟随这次选择，旋转或下次打开普通文件选择器时不会把章节误拆成多本。 */
    PickerImport(Context context, List<Uri> selected, Mode mode) {
        app = context.getApplicationContext();
        // 超出的文件不打开、不申请授权，也不记作失败书籍：一份合集可能对应多本漫画。
        total = Math.min(selected.size(), MAX_FILES);
        overflow = selected.size() - total;
        ArrayList<Uri> uris = new ArrayList<>(selected.subList(0, total));
        // No Activity or UI object crosses onto the worker.
        Executors.defaultThreadFactory().newThread(() -> run(uris, mode)).start();
    }

    private void run(ArrayList<Uri> uris, Mode mode) {
        int newBooks = 0, repeated = 0, failures = 0;
        StringBuilder problems = new StringBuilder();
        try {
            BookStore store = new BookStore(app);
            store.prepareImport(signal);
            for (int i = 0; i < uris.size(); i++) {
                signal.throwIfCanceled();
                int position = i + 1;
                postProgress(position, "", null, 0, -1);
                // The progress callback is the only place a name is known before the read starts;
                // remember it so a failure can be reported as "file name + reason", not just an index.
                String[] currentName = {""};
                try {
                    BookStore.ImportProgress progress = (file, step, count, total) -> {
                        if (file != null && !file.isEmpty()) currentName[0] = file;
                        postProgress(position, file, step, count, total);
                    };
                    // 单次查询和打开来源；停止后仍回显已提交的书和已知失败项。
                    Uri uri = uris.get(i);
                    BookStore.ImportBatch batch;
                    if (mode == Mode.IMAGE_FOLDERS)
                        batch = store.importImageCollection(uri, signal, progress, this::chooseImageFolders);
                    else if (mode == Mode.EPUB_COMIC)
                        batch = store.importEpubComic(uri, signal, progress);
                    else if (mode == Mode.PDF_COMIC)
                        batch = store.importPdfComic(uri, signal, progress);
                    else batch = store.importSelection(uri, null, signal, null, progress, null, null);
                    newBooks += batch.added;
                    repeated += batch.duplicates;
                    failures += batch.failures.size();
                    for (String failure : batch.failures) {
                        problems.append("• 文件 ").append(position).append("：").append(failure).append('\n');
                    }
                    if (batch.stopped) break;
                } catch (OperationCanceledException ex) {
                    if (signal.isCanceled()) throw ex;
                    failures++;
                    problems.append("• ").append(label(currentName[0], position)).append("：读取已中止\n");
                } catch (Exception ex) {
                    if (signal.isCanceled()) break;
                    failures++;
                    problems.append("• ").append(label(currentName[0], position)).append("：").append(message(ex)).append('\n');
                }
            }
        } catch (OperationCanceledException ex) {
            if (!signal.isCanceled()) problems.append("导入已中止");
        } catch (Exception ex) {
            if (!signal.isCanceled()) problems.append("准备书库失败：").append(message(ex));
        }
        final int inserted = newBooks, skipped = repeated, broken = failures;
        MAIN.post(() -> {
            added = inserted;
            duplicates = skipped;
            failed = broken;
            errors = problems.toString();
            done = true;
            if (active == this) active = null;
            notifyView();
        });
    }

    /** 只在已完成 ZIP 索引、尚未写入副本时等待。停止整批也能唤醒等待，不必轮询或重开文档。 */
    private boolean chooseImageFolders(String title, List<String> folders) {
        ChoiceRequest request = new ChoiceRequest(title, folders);
        signal.setOnCancelListener(request.done::countDown);
        MAIN.post(() -> {
            if (stopping) return;
            choice = request;
            notifyView();
        });
        try {
            request.done.await();
            signal.throwIfCanceled();
            return request.combine;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            signal.cancel();
            MAIN.post(this::stop);
            throw new OperationCanceledException();
        } finally {
            signal.setOnCancelListener(null);
        }
    }

    /** 主线程一次性提交决定。先撤下请求再唤醒工作线程，避免快速点按重复提交。 */
    void answer(ChoiceRequest request, boolean combine) {
        if (choice != request || stopping) return;
        choice = null;
        request.combine = combine;
        request.done.countDown();
        notifyView();
    }

    private void postProgress(int index, String file, BookStore.ImportPhase step, long count, long contentLength) {
        MAIN.post(() -> {
            item = index;
            name = file;
            phase = step;
            bytes = count;
            size = contentLength;
            if (!stopping) notifyView();
        });
    }

    void stop() {
        if (stopping || done) return;
        stopping = true;
        choice = null;
        notifyView();
        Executors.defaultThreadFactory().newThread(signal::cancel).start();
    }

    void notifyView() { if (listener != null) listener.run(); }

    // ---- v4 §6.2 导入来源面板：内置路径置顶，来源按需出现 ----

    /** 内置来源置顶；当前扩展包契约只有 txt-report，没有导入能力来源，不渲染灰色死入口。 */
    static String[] sourceItems(Context c) {
        return new String[]{"选择文件", "扫描文件夹"};
    }

    static String sourceNote(Context c) {
        return "选择文件一步到系统文件选择器；扫描文件夹批量导入已授权目录。"
                + "\n当前没有已启用的导入来源扩展；本地导入始终可用。";
    }

    /** P1-B 未就绪时底部链接只指向真实「扩展已安装/暂无来源」说明，绝不打开假市场。 */
    static String extensionBoundaryText(Context c) {
        int installed = 0, enabled = 0;
        try {
            for (ExtensionPackStore.Installed item : new ExtensionPackStore(c).list()) {
                installed++;
                if (item.enabled) enabled++;
            }
        } catch (Exception unreadable) { /* 清单读不到时按 0 呈现，不编造来源 */ }
        return "当前已安装扩展 " + installed + " 个（已启用 " + enabled + " 个），其中没有导入来源扩展。"
                + "\n本地选择文件与扫描文件夹不依赖扩展包，始终可用。"
                + "\n此处不提供扩展市场或虚构来源入口；若后续出现真实来源扩展，会在已启用列表出现。";
    }

    /**
     * 把底层异常消息归入「权限 / 超限 / 格式或解析 / 其他」四类，分类依据只读取既有文案，
     * 不新增依赖也不改写原始消息：前缀之后始终保留全文，复制清单/另存 txt 仍可拿到细节。
     * 文件选择导入与文件夹导入共用本函数，避免两条入口的原因口径不一致。
     */
    static String message(Throwable e) {
        String raw = e.getMessage();
        String detail = raw == null || raw.isEmpty() ? e.getClass().getSimpleName() : raw;
        String lower = detail.toLowerCase(Locale.ROOT);
        if (lower.contains("请通过系统文件选择器授权原文件") || lower.contains("未获得原文件的持久读取授权")) {
            return "「权限」" + detail;
        }
        if ((lower.contains("不能超过") && (lower.contains("mb") || lower.contains("上限")))
                || (lower.contains("超过") && lower.contains("上限")) || lower.contains("toolarge")) {
            return "「超限」" + detail;
        }
        if (lower.contains("请选择 txt") || lower.contains("pdf") || lower.contains("epub") || lower.contains("不是有效的")
                || lower.contains("spine") || lower.contains("opf") || lower.contains("container.xml")
                || lower.contains("manifest") || lower.contains("编码") || lower.contains("bom")
                || lower.contains("格式") || lower.contains("解析") || lower.contains("drm")
                || lower.contains("解码") || lower.contains("不支持的电子书")) {
            return "「格式或解析」" + detail;
        }
        return "「其他」" + detail;
    }

    /** 失败条目先给文件名；读不到名字（例如连文件名都无法查询）时才退回序号。 */
    private static String label(String knownName, int position) {
        return knownName == null || knownName.trim().isEmpty() ? "文件 " + position : knownName;
    }
}
