package org.openleaf.reader;

import android.content.Context;

import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.DownloadUseCase;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** Process-local bridge from the task centre to the transfer that owns an active download. */
final class DownloadJobRunner {
    private static final ConcurrentHashMap<String, AssetDownloader.TransferControl> ACTIVE = new ConcurrentHashMap<>();

    private static final java.util.Set<String> FINALIZING = ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.ExecutorService REPLAY_WORKER =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private DownloadJobRunner() { }

    static boolean isRunning(String jobId) { return ACTIVE.containsKey(jobId); }
    static boolean isFinalizing(String jobId) { return FINALIZING.contains(jobId); }
    static boolean isAnythingRunning() { return !ACTIVE.isEmpty(); }

    static boolean requestPause(String jobId) {
        AssetDownloader.TransferControl transfer = ACTIVE.get(jobId);
        if (transfer == null || isFinalizing(jobId)) return false;
        transfer.cancel();
        return true;
    }

    static DownloadUseCase.Summary run(Context context, List<DownloadUseCase.Request> requests,
                                       ContentContracts.JobRepository jobs, String jobId,
                                       AssetDownloader.TransferControl transfer, ItemListener listener) {
        return run(requests, jobs, jobId, transfer, new AssetDownloader(context, transfer), listener);
    }

    static DownloadUseCase.Summary run(List<DownloadUseCase.Request> requests,
                                       ContentContracts.JobRepository jobs, String jobId,
                                       AssetDownloader.TransferControl transfer, DownloadUseCase.Fetcher fetcher,
                                       ItemListener listener) {
        if (ACTIVE.putIfAbsent(jobId, transfer) != null) throw new IllegalStateException("该下载任务正在执行");
        try {
            return executeOwned(requests, jobs, jobId, transfer, fetcher, listener);
        } finally {
            ACTIVE.remove(jobId, transfer);
        }
    }

    private static DownloadUseCase.Summary executeOwned(List<DownloadUseCase.Request> requests,
            ContentContracts.JobRepository jobs, String jobId, AssetDownloader.TransferControl transfer,
            DownloadUseCase.Fetcher fetcher, ItemListener listener) {
        return DownloadUseCase.run(requests, jobs, jobId, fetcher, new DownloadUseCase.Progress() {
            @Override public void onItemDone(int processed, int total, DownloadUseCase.Result result) {
                if (listener != null) listener.onItemDone(processed, total, result);
            }
            @Override public boolean cancelled() { return transfer.cancelled(); }
        });
    }

    static OpdsResult runOpds(Context context, List<DownloadUseCase.Request> requests,
                              ContentContracts.JobRepository jobs, String jobId,
                              AssetDownloader.TransferControl transfer, ItemListener listener) {
        Context app = context.getApplicationContext();
        if (ACTIVE.putIfAbsent(jobId, transfer) != null) throw new IllegalStateException("该下载任务正在执行");
        try {
            DownloadUseCase.Summary result = executeOwned(requests, jobs, jobId, transfer,
                    new AssetDownloader(app, transfer), listener);
            FINALIZING.add(jobId);
            return new OpdsResult(result, importOpdsResults(app, jobs.items(jobId)));
        } finally {
            FINALIZING.remove(jobId);
            ACTIVE.remove(jobId, transfer);
        }
    }

    static final class OpdsResult {
        final DownloadUseCase.Summary summary;
        final String importMessage;
        OpdsResult(DownloadUseCase.Summary summary, String importMessage) {
            this.summary = summary;
            this.importMessage = importMessage;
        }
    }

    static boolean startOpdsReplay(Context context, SqliteJobRepository jobs, String jobId,
                                   java.util.function.Function<AssetDownloader.TransferControl, AssetDownloader> downloader,
                                   java.util.function.Consumer<String> finished) {
        Context app = context.getApplicationContext();
        AssetDownloader.TransferControl transfer = new AssetDownloader.TransferControl();
        if (ACTIVE.putIfAbsent(jobId, transfer) != null) return false;
        try {
            REPLAY_WORKER.execute(() -> {
                String message;
                try {
                    SqliteJobRepository.JobSummary job = jobs.listJobs().stream()
                            .filter(entry -> jobId.equals(entry.id) && "download".equals(entry.kind))
                            .findFirst().orElseThrow(() -> new IllegalArgumentException("下载任务不存在"));
                    List<ContentContracts.JobItem> items = jobs.items(jobId);
                    DownloadUseCase.Summary result = OpdsDownloadReplay.run(job.sourceTree, jobs, jobId, items,
                            plan -> executeOwned(plan, jobs, jobId, transfer, downloader.apply(transfer), null));
                    FINALIZING.add(jobId);
                    message = (result.paused ? "下载已暂停，断点保留" : "下载完成：成功 " + result.succeeded
                            + " · 失败 " + result.failed) + importOpdsResults(app, jobs.items(jobId));
                } catch (RuntimeException unavailable) {
                    message = "无法继续下载，请刷新任务记录";
                } finally {
                    FINALIZING.remove(jobId);
                    ACTIVE.remove(jobId, transfer);
                }
                finished.accept(message);
            });
        } catch (RuntimeException rejected) {
            ACTIVE.remove(jobId, transfer);
            throw rejected;
        }
        return true;
    }

    static List<DownloadUseCase.Request> videoResumePlan(String source, String state, List<ContentContracts.JobItem> items) {
        if (org.openleaf.reader.core.MediaDownloads.keyFromJobSource(source) == null
                || !("PENDING".equals(state) || "PAUSED".equals(state) || "RUNNING".equals(state))
                || items.size() != 1 || items.get(0).state != ContentContracts.ItemState.PENDING) return null;
        try {
            List<DownloadUseCase.Request> plan = DownloadUseCase.restorePlan(items);
            return MediaSourceClient.directVideoExtension(plan.get(0).url) != null ? plan : null;
        } catch (IllegalArgumentException incomplete) { return null; }
    }

    static boolean startVideoRecovery(Context context, SqliteJobRepository jobs, String jobId, boolean resume,
                                      java.util.function.Function<AssetDownloader.TransferControl, AssetDownloader> downloader,
                                      java.util.function.Consumer<String> finished) {
        Context app = context.getApplicationContext();
        AssetDownloader.TransferControl owner = new AssetDownloader.TransferControl();
        if (ACTIVE.putIfAbsent(jobId, owner) != null) return false;
        if (!resume) FINALIZING.add(jobId);
        try {
            REPLAY_WORKER.execute(() -> {
                String message;
                try {
                    SqliteJobRepository.JobSummary job = jobs.listJobs().stream()
                            .filter(entry -> jobId.equals(entry.id) && "download".equals(entry.kind))
                            .findFirst().orElseThrow(() -> new IllegalArgumentException("视频任务不存在"));
                    message = recoverVideo(app, jobs, job, owner, resume, downloader);
                } catch (java.io.IOException | RuntimeException error) {
                    message = "视频登记未完成，请刷新任务记录";
                } finally {
                    FINALIZING.remove(jobId);
                    ACTIVE.remove(jobId, owner);
                }
                finished.accept(message);
            });
        } catch (RuntimeException rejected) {
            FINALIZING.remove(jobId);
            ACTIVE.remove(jobId, owner);
            throw rejected;
        }
        return true;
    }

    private static String recoverVideo(Context app, SqliteJobRepository jobs, SqliteJobRepository.JobSummary job,
                                       AssetDownloader.TransferControl owner, boolean resume,
                                       java.util.function.Function<AssetDownloader.TransferControl, AssetDownloader> downloader)
            throws java.io.IOException {
        String key = org.openleaf.reader.core.MediaDownloads.keyFromJobSource(job.sourceTree);
        List<ContentContracts.JobItem> items = jobs.items(job.id);
        if (key == null) return "该视频任务没有可用的媒体关联";
        if (resume) {
            var plan = videoResumePlan(job.sourceTree, job.state, items);
            if (plan == null || app.getSharedPreferences(org.openleaf.reader.core.MediaDownloads.PREFS, 0).contains(key))
                return "视频任务不可继续，或该视频已有下载";
            var result = executeOwned(plan, jobs, job.id, owner, downloader.apply(owner), null);
            if (result.paused) return "下载已暂停，断点保留";
            if (result.succeeded != 1) return "未能继续下载，请在原媒体源检查链接";
            FINALIZING.add(job.id);
            items = jobs.items(job.id);
        } else if (!"DONE".equals(job.state)) return "视频下载尚未完成";
        return VideoDownloadIndex.register(app, key, items, null)
                ? "已登记到已下载视频" : "无法登记：文件不可用或已有其他下载";
    }

    static boolean hasUnimportedOpdsFile(Context app, List<ContentContracts.JobItem> items) {
        return hasUnimportedOpdsFile(new java.io.File(app.getFilesDir(), "downloads"), items);
    }

    static boolean hasUnimportedOpdsFile(java.io.File root, List<ContentContracts.JobItem> items) {
        for (ContentContracts.JobItem item : items) {
            if (item.state != ContentContracts.ItemState.DONE) continue;
            try {
                java.io.File file = opdsOutput(root, item.bookId);
                if (file != null && file.isFile()) return true;
            } catch (java.io.IOException unavailable) { /* Unresolvable paths are not import candidates. */ }
        }
        return false;
    }

    private static java.io.File opdsOutput(java.io.File root, String path) throws java.io.IOException {
        if (path == null) return null;
        java.io.File file = new java.io.File(path).getCanonicalFile();
        return root.getCanonicalFile().equals(file.getParentFile()) ? file : null;
    }

    private static String importOpdsResults(Context app, List<ContentContracts.JobItem> items) {
        int added = 0, duplicates = 0, unavailable = 0;
        BookStore store = new BookStore(app);
        for (ContentContracts.JobItem item : items) {
            if (item.state != ContentContracts.ItemState.DONE) continue;
            String path = item.bookId;
            try {
                java.io.File file = opdsOutput(new java.io.File(app.getFilesDir(), "downloads"), path);
                if (file == null) { unavailable++; continue; }
                if (!file.exists()) continue; // Prior import may already have removed its staging file.
                if (!file.isFile()) { unavailable++; continue; }
                BookStore.ImportResult result = store.importDownloadedBook(file,
                        new android.os.CancellationSignal());
                if (result.duplicate) duplicates++; else added++;
                if (!file.delete() && file.exists()) android.util.Log.w("OpenLeafDownload", "Imported staging file retained");
            } catch (Exception failure) {
                android.util.Log.w("OpenLeafDownload", "Downloaded book import failed: " + failure.getClass().getSimpleName());
                unavailable++;
            }
        }
        if (added + duplicates + unavailable == 0) return "";
        return " · 入库 " + added + " · 重复 " + duplicates
                + (unavailable == 0 ? "" : " · 本轮未入库 " + unavailable);
    }

    interface ItemListener { void onItemDone(int processed, int total, DownloadUseCase.Result result); }
}
