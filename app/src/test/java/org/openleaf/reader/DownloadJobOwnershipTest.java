package org.openleaf.reader;

import org.junit.Test;
import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.DownloadUseCase;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class DownloadJobOwnershipTest {
    private final List<DownloadUseCase.Request> plan = List.of(
            new DownloadUseCase.Request("https://example.invalid/sample.epub", "sample.epub", "", 10));

    @Test public void newJobsHaveSeparateIdsAndRemainPendingUntilDispatched() {
        ContentContracts.JobRepository jobs = new ContentContracts.InMemoryJobRepository();
        String first = DownloadUseCase.enqueue(jobs, "opds", plan);
        String second = DownloadUseCase.enqueue(jobs, "opds", plan);
        assertNotEquals(first, second);
        assertEquals(ContentContracts.JobState.PENDING, jobs.snapshot(first).state);
        assertEquals(ContentContracts.JobState.PENDING, jobs.snapshot(second).state);
        assertEquals(plan.get(0).url, DownloadUseCase.restorePlan(jobs.items(first)).get(0).url);
        DownloadUseCase.run(plan, jobs, first, request -> {
            assertEquals(ContentContracts.JobState.RUNNING, jobs.snapshot(first).state);
            return DownloadUseCase.Result.ok("first", "");
        }, null);
        assertEquals(ContentContracts.JobState.PENDING, jobs.snapshot(second).state);
        assertEquals(ContentContracts.JobState.DONE, jobs.snapshot(first).state);
    }

    @Test public void pauseByIdTargetsOnlyTheActiveTransferAndKeepsItsItemPending() throws Exception {
        ContentContracts.JobRepository jobs = new ContentContracts.InMemoryJobRepository();
        String id = DownloadUseCase.enqueue(jobs, "opds", plan);
        String other = DownloadUseCase.enqueue(jobs, "media-video", plan);
        AssetDownloader.TransferControl transfer = new AssetDownloader.TransferControl();
        CountDownLatch inside = new CountDownLatch(1), finish = new CountDownLatch(1);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            var running = worker.submit(() -> DownloadJobRunner.run(plan, jobs, id, transfer, request -> {
                inside.countDown();
                try { assertTrue(finish.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                transfer.check();
                throw new AssertionError("active transfer did not observe pause");
            }, (processed, total, result) -> fail("paused item emitted completion")));
            assertTrue(inside.await(5, TimeUnit.SECONDS));
            assertTrue(DownloadJobRunner.isRunning(id));
            assertFalse(DownloadJobRunner.requestPause(other));
            assertFalse(transfer.cancelled());
            assertTrue(DownloadJobRunner.requestPause(id));
            finish.countDown();
            DownloadUseCase.Summary result = running.get(5, TimeUnit.SECONDS);
            assertTrue(result.paused);
            assertEquals(0, result.failed);
            assertEquals(ContentContracts.ItemState.PENDING, jobs.items(id).get(0).state);
            assertEquals(ContentContracts.JobState.PAUSED, jobs.snapshot(id).state);
            assertEquals(ContentContracts.JobState.PENDING, jobs.snapshot(other).state);
            assertFalse(DownloadJobRunner.isRunning(id));
            assertFalse(DownloadJobRunner.requestPause(id));
        } finally {
            finish.countDown();
            worker.shutdownNow();
        }
    }

    @Test public void competingRunIsRejectedAndReservationIsReleasedAfterUnexpectedExit() throws Exception {
        ContentContracts.JobRepository jobs = new ContentContracts.InMemoryJobRepository();
        String id = DownloadUseCase.enqueue(jobs, "opds", plan);
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            var original = worker.submit(() -> {
                assertThrows(AssertionError.class, () -> DownloadUseCase.run(plan, jobs, id, request -> {
                    inside.countDown();
                    try { assertTrue(finish.await(5, TimeUnit.SECONDS)); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                    throw new AssertionError("injected exit before checkpoint");
                }, null));
            });
            assertTrue(inside.await(5, TimeUnit.SECONDS));
            assertThrows(IllegalStateException.class, () -> DownloadUseCase.run(plan, jobs, id,
                    request -> { throw new AssertionError("competing fetch ran"); }, null));
            assertEquals(ContentContracts.ItemState.PENDING, jobs.items(id).get(0).state);
            finish.countDown();
            original.get(5, TimeUnit.SECONDS);
            assertEquals(1, DownloadUseCase.run(plan, jobs, id,
                    request -> DownloadUseCase.Result.ok("retried", ""), null).succeeded);
            assertEquals("retried", jobs.items(id).get(0).bookId);
        } finally {
            finish.countDown();
            worker.shutdownNow();
        }
    }
}
