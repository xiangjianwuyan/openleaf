package org.openleaf.reader;

import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.DownloadUseCase;

import java.util.List;

/** Only OPDS downloads have enough durable metadata to replay and then import their files. */
final class OpdsDownloadReplay {
    private OpdsDownloadReplay() { }

    static DownloadUseCase.Summary run(String source, ContentContracts.JobRepository jobs, String jobId,
            List<ContentContracts.JobItem> items,
            java.util.function.Function<List<DownloadUseCase.Request>, DownloadUseCase.Summary> execute) {
        if (!isEligible(source, jobs.snapshot(jobId).state.name(), items))
            throw new IllegalArgumentException("该 OPDS 下载记录不能继续");
        return execute.apply(DownloadUseCase.restorePlan(items));
    }

    static boolean isEligible(String source, String state, List<ContentContracts.JobItem> items) {
        boolean queued = "PENDING".equals(state);
        if (!"opds".equals(source) || items.isEmpty()
                || !(queued || "PAUSED".equals(state) || "RUNNING".equals(state) || "DONE".equals(state))) return false;
        boolean pending = false;
        for (ContentContracts.JobItem item : items) {
            if (item.state == ContentContracts.ItemState.PENDING) pending = true;
            // A queued task has not executed any item. Refuse inconsistent persisted state.
            else if (queued || item.state != ContentContracts.ItemState.DONE) return false;
        }
        if ("PAUSED".equals(state) && !pending || "DONE".equals(state) && pending) return false;
        try {
            DownloadUseCase.restorePlan(items);
            return true;
        } catch (IllegalArgumentException incomplete) {
            return false;
        }
    }
}
