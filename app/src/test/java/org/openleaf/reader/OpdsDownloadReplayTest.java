package org.openleaf.reader;

import org.junit.Test;
import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.DownloadUseCase;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.*;

public class OpdsDownloadReplayTest {
    private final List<DownloadUseCase.Request> plan = List.of(
            new DownloadUseCase.Request("https://example.invalid/first", "first.epub", "", 10),
            new DownloadUseCase.Request("https://example.invalid/second", "second.epub", "", 20));

    @Test public void pausedAndInterruptedOpdsResumeOnlyPendingItemUnderOriginalKey() {
        for (ContentContracts.JobState state : List.of(ContentContracts.JobState.PAUSED, ContentContracts.JobState.RUNNING)) {
            ContentContracts.JobRepository jobs = new ContentContracts.InMemoryJobRepository();
            String id = DownloadUseCase.enqueue(jobs, "opds", plan);
            jobs.checkpoint(id, 0, ContentContracts.ItemState.DONE, "already-published", null, state, 1, 1, 0, 0);
            String key = ContentContracts.hashHex(id.getBytes(StandardCharsets.UTF_8)) + "-1";
            int[] fetched = {0};
            DownloadUseCase.Summary summary = OpdsDownloadReplay.run("opds", jobs, id, jobs.items(id),
                    restored -> DownloadUseCase.run(restored, jobs, id, request -> {
                        fetched[0]++;
                        assertEquals(key, request.stagingKey);
                        assertEquals("second.epub", request.fileName);
                        return DownloadUseCase.Result.ok("new-file", "");
                    }, null));
            assertEquals(1, fetched[0]);
            assertEquals(2, summary.succeeded);
            assertEquals("already-published", jobs.items(id).get(0).bookId);
            assertEquals("new-file", jobs.items(id).get(1).bookId);
            assertEquals(ContentContracts.JobState.DONE, jobs.snapshot(id).state);
        }
    }

    @org.junit.Rule public org.junit.rules.TemporaryFolder temporary = new org.junit.rules.TemporaryFolder();

    @Test public void allDoneCanFinalizeWithoutNetworkAndOnlyLocalPublishedFilesQualify() throws Exception {
        var jobs = new ContentContracts.InMemoryJobRepository();
        String id = DownloadUseCase.enqueue(jobs, "opds", plan);
        java.io.File root = temporary.newFolder("downloads");
        java.io.File outside = temporary.newFile("outside.epub");
        java.io.File published = new java.io.File(root, "first.epub");
        assertTrue(published.createNewFile());
        jobs.checkpoint(id, 0, ContentContracts.ItemState.DONE, published.getPath(), null,
                ContentContracts.JobState.RUNNING, 1, 1, 0, 0);
        jobs.checkpoint(id, 1, ContentContracts.ItemState.DONE, outside.getPath(), null,
                ContentContracts.JobState.RUNNING, 2, 2, 0, 0);
        assertEquals(2, OpdsDownloadReplay.run("opds", jobs, id, jobs.items(id),
                restored -> DownloadUseCase.run(restored, jobs, id,
                        request -> { throw new AssertionError("finalization fetched a completed file"); }, null)).succeeded);
        assertTrue(OpdsDownloadReplay.isEligible("opds", "DONE", jobs.items(id)));
        assertFalse(OpdsDownloadReplay.isEligible("opds", "PENDING", jobs.items(id)));
        assertTrue(DownloadJobRunner.hasUnimportedOpdsFile(root, jobs.items(id)));
        assertTrue(published.delete());
        assertFalse(DownloadJobRunner.hasUnimportedOpdsFile(root, jobs.items(id)));
    }

    @Test public void queuedOpdsResumesUnderOriginalKeysBeforeAnyWorkerStarted() {
        var jobs = new ContentContracts.InMemoryJobRepository();
        String id = DownloadUseCase.enqueue(jobs, "opds", plan);
        assertEquals(ContentContracts.JobState.PENDING, jobs.snapshot(id).state);
        assertTrue(OpdsDownloadReplay.isEligible("opds", "PENDING", jobs.items(id)));
        var keys = new java.util.ArrayList<String>();
        var summary = OpdsDownloadReplay.run("opds", jobs, id, jobs.items(id),
                restored -> DownloadUseCase.run(restored, jobs, id, request -> {
                    keys.add(request.stagingKey);
                    return DownloadUseCase.Result.ok(request.fileName, "");
                }, null));
        String prefix = ContentContracts.hashHex(id.getBytes(StandardCharsets.UTF_8));
        assertEquals(List.of(prefix + "-0", prefix + "-1"), keys);
        assertEquals(2, summary.succeeded);
        assertEquals(ContentContracts.JobState.DONE, jobs.snapshot(id).state);
    }

    @Test public void refusesNonOpdsLegacyAndFailedEntriesWithoutFetching() {
        var jobs = new ContentContracts.InMemoryJobRepository();
        String id = DownloadUseCase.enqueue(jobs, "opds", plan);
        assertFalse(OpdsDownloadReplay.isEligible("media-video", "PENDING", jobs.items(id)));
        jobs.updateState(id, ContentContracts.JobState.PAUSED, 0, 0, 0, 0);
        assertThrows(IllegalArgumentException.class, () -> OpdsDownloadReplay.run("media-video", jobs, id,
                jobs.items(id), ignored -> { throw new AssertionError("video unexpectedly replayed"); }));
        assertFalse(OpdsDownloadReplay.isEligible("opds", "PAUSED", List.of(
                new ContentContracts.JobItem(0, plan.get(0).url, "first.epub", "epub", 10))));
        jobs.checkpoint(id, 0, ContentContracts.ItemState.FAILED, null, "network", ContentContracts.JobState.PAUSED, 1, 0, 0, 1);
        assertThrows(IllegalArgumentException.class, () -> OpdsDownloadReplay.run("opds", jobs, id,
                jobs.items(id), ignored -> { throw new AssertionError("failed entry unexpectedly replayed"); }));
    }
}
