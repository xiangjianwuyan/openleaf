package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.os.Bundle;

import org.openleaf.reader.core.MediaAttribution;
import org.openleaf.reader.core.ReadingLedger;
import org.openleaf.reader.core.ReadingTimeWindow;

import java.io.File;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Real SQLite regression using production DDL and exclusively owned temporary databases. */
public final class StatsReliabilityInstrumentation extends Instrumentation {
    private static final String DAY = "2026-12-04";
    private final List<File> ownedFiles = new ArrayList<>();
    private final StringBuilder report = new StringBuilder();
    private Context target;
    private int passed, failed;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        try {
            target = getTargetContext();
            require("org.openleaf.reader.localreaderqa".equals(target.getPackageName()), "isolated QA target");
            check("100 replays commit one book and one media event", this::repeatedEvents);
            check("independent concurrent connections commit each event once", this::concurrentEvents);
            check("same identity with changed payload reports conflict", this::changedPayload);
            check("opaque token retry retains first day across reopen", this::crossDayRetry);
            check("aggregate failure rolls back book event and media source", this::rollbackOnFailure);
            check("unknown book leaves no orphan event", this::unknownBook);
            check("legacy differences are read only", this::legacyDifferences);
            check("cross-day window writes short fragments and rejects changed replay", this::splitWindow);
            check("second-day failure rolls back entire media window", this::splitWindowRollback);
            check("overlapping text and audio windows stay additive by date and kind", this::overlappingWindows);
        } catch (Throwable error) { fail("setup", error); }
        finally {
            for (File file : ownedFiles) {
                try { require(SQLiteDatabase.deleteDatabase(file), "delete owned SQLite fixture"); }
                catch (Throwable error) { fail("cleanup owned database", error); }
            }
            log("RESULT passed=" + passed + " failed=" + failed);
            log("SCOPE: production DDL and real SQLite transactions; no user statistics are read, changed, or cleared.");
            Bundle result = new Bundle();
            result.putString("stream", report.toString());
            result.putInt("passed", passed); result.putInt("failed", failed);
            finish(failed == 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        }
    }

    private void splitWindow() throws Exception {
        try (Fixture f = fixture()) {
            seedBook(f.db, "book");
            var store = store(f.db, DAY);
            var first = LocalDate.parse(DAY);
            var next = first.plusDays(1);
            var id = UUID.randomUUID();
            var kind = ReadingLedger.Kind.TEXT;
            var days = java.util.Map.of(next, 2L, first, 1L);
            require(store.recordWindow(id, "book", kind, java.util.Map.of(first, 2L), null, null)
                    == ReadingStatsStore.WriteResult.IGNORED, "threshold applies to total");
            require(store.recordWindow(id, "book", kind, days, null, null)
                    == ReadingStatsStore.WriteResult.INSERTED, "split write");
            require(store.recordWindow(id, "book", kind, days, null, null)
                    == ReadingStatsStore.WriteResult.DUPLICATE, "same window replay");
            try {
                store.recordWindow(id, "book", kind, java.util.Map.of(first, 1L), null, null);
                throw new AssertionError("shorter replay accepted");
            } catch (IllegalArgumentException expected) { /* conflicting replay */ }
            eq(1, scalar(f.db, "SELECT seconds FROM reading_time WHERE day='2026-12-04'"), "first day");
            eq(2, scalar(f.db, "SELECT seconds FROM reading_time WHERE day='2026-12-05'"), "second day");
            eq(2, scalar(f.db, "SELECT COUNT(*) FROM reading_sessions"), "two fragments");
            require(store.ledgerDifferences().isEmpty(), "totals match events");
        }
    }

    private void overlappingWindows() throws Exception {
        try (Fixture f = fixture()) {
            seedBook(f.db, "book");
            var store = store(f.db, DAY);
            var first = LocalDate.parse(DAY);
            var second = first.plusDays(1);
            var zone = ZoneId.of("UTC");
            long wall = second.atStartOfDay(zone).toInstant().toEpochMilli();
            var text = new ReadingTimeWindow(1000, wall - 3000, zone).secondsByDay(6000, 3, 60);
            var audio = new ReadingTimeWindow(2000, wall - 2000, zone).secondsByDay(9000, 3, 60);
            var textKind = ReadingLedger.Kind.TEXT;
            var audioKind = ReadingLedger.Kind.AUDIO;
            var subject = MediaAttribution.id(audioKind, "overlap");
            var textId = UUID.randomUUID();
            var audioId = UUID.randomUUID();
            require(store.recordWindow(textId, "book", textKind, text, null, null)
                    == ReadingStatsStore.WriteResult.INSERTED, "text window");
            require(store.recordWindow(audioId, subject, audioKind, audio, "overlap", "Audio")
                    == ReadingStatsStore.WriteResult.INSERTED, "audio window");
            require(store.recordWindow(audioId, subject, audioKind, audio, "overlap", "Audio")
                    == ReadingStatsStore.WriteResult.DUPLICATE, "audio replay");
            var byKind = store.totalsByKind();
            eq(5, byKind.get(textKind), "text duration");
            eq(7, byKind.get(audioKind), "audio duration");
            eq(12, store.totalSeconds(), "additive total rather than eight seconds net");
            eq(5, scalar(f.db, "SELECT SUM(seconds) FROM reading_sessions WHERE day='2026-12-04'"), "first day");
            eq(7, scalar(f.db, "SELECT SUM(seconds) FROM reading_sessions WHERE day='2026-12-05'"), "second day");
            eq(4, scalar(f.db, "SELECT COUNT(*) FROM reading_sessions"), "four fragments after replay");
            require(store.ledgerDifferences().isEmpty(), "totals match events");
        }
    }

    private void splitWindowRollback() throws Exception {
        try (Fixture f = fixture()) {
            var store = store(f.db, DAY);
            var kind = ReadingLedger.Kind.AUDIO;
            var subject = MediaAttribution.id(kind, "window");
            var id = UUID.randomUUID();
            var first = LocalDate.parse(DAY);
            var days = java.util.Map.of(first, 1L, first.plusDays(1), 2L);
            f.db.execSQL("CREATE TRIGGER fail_next_day BEFORE INSERT ON media_time "
                    + "WHEN NEW.day='2026-12-05' BEGIN SELECT RAISE(ABORT,'test'); END");
            try {
                store.recordWindow(id, subject, kind, days, "window", "Audio");
                throw new AssertionError("second fragment did not fail");
            } catch (SQLiteException expected) { /* transaction must roll back */ }
            for (String table : List.of("reading_sessions", "media_time", "media_sources"))
                eq(0, scalar(f.db, "SELECT COUNT(*) FROM " + table), "rollback " + table);
            f.db.execSQL("DROP TRIGGER fail_next_day");
            require(store.recordWindow(id, subject, kind, days, "window", "Audio")
                    == ReadingStatsStore.WriteResult.INSERTED, "retry after rollback");
            eq(3, scalar(f.db, "SELECT SUM(seconds) FROM media_time"), "media window total");
        }
    }

    private void repeatedEvents() throws Exception {
        try (Fixture f = fixture()) {
            seedBook(f.db, "book");
            ReadingStatsStore store = store(f.db, DAY);
            ReadingLedger.Segment book = event("book-event", "book", DAY, ReadingLedger.Kind.TEXT, 90);
            String mediaId = MediaAttribution.id(ReadingLedger.Kind.AUDIO, "media");
            ReadingLedger.Segment media = event("media-event", mediaId, DAY, ReadingLedger.Kind.AUDIO, 90);
            for (int i = 0; i < 100; i++) {
                ReadingStatsStore.WriteResult expected = i == 0 ? ReadingStatsStore.WriteResult.INSERTED : ReadingStatsStore.WriteResult.DUPLICATE;
                require(store.recordBookEvent(book) == expected, "book insert/replay result");
                require(store.recordMediaEvent("media", "Audio", media) == expected, "media insert/replay result");
            }
            totals(f.db, "book", "reading_time", "book_id", 90, 1);
            totals(f.db, mediaId, "media_time", "source_id", 90, 1);
            eq(1, scalar(f.db, "SELECT COUNT(*) FROM media_sources"), "one media source");
            require(store.ledgerDifferences().isEmpty(), "events and aggregates agree");
        }
    }

    private void concurrentEvents() throws Exception {
        try (Fixture f = fixture()) {
            seedBook(f.db, "concurrent-book");
            String mediaId = MediaAttribution.id(ReadingLedger.Kind.COMIC, "concurrent-media");
            ReadingLedger.Segment book = event("concurrent-book-event", "concurrent-book", DAY, ReadingLedger.Kind.TEXT, 90);
            ReadingLedger.Segment media = event("concurrent-media-event", mediaId, DAY, ReadingLedger.Kind.COMIC, 90);
            CountDownLatch ready = new CountDownLatch(4), start = new CountDownLatch(1), done = new CountDownLatch(4);
            ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();
            List<Thread> writers = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                Thread writer = new Thread(() -> {
                    try (SQLiteDatabase connection = SQLiteDatabase.openDatabase(f.file.getAbsolutePath(), null, SQLiteDatabase.OPEN_READWRITE)) {
                        connection.setForeignKeyConstraintsEnabled(true);
                        ReadingStatsStore store = store(connection, DAY);
                        ready.countDown();
                        require(start.await(5, TimeUnit.SECONDS), "writer start deadline");
                        for (int replay = 0; replay < 25; replay++) {
                            store.recordBookEvent(book);
                            store.recordMediaEvent("concurrent-media", "Comic", media);
                        }
                    } catch (Throwable error) { errors.add(error); }
                    finally { done.countDown(); }
                }, "stats-sqlite-writer-" + i);
                writers.add(writer); writer.start();
            }
            try {
                require(ready.await(5, TimeUnit.SECONDS), "all SQLite writers ready");
                start.countDown();
                require(done.await(30, TimeUnit.SECONDS), "SQLite writers finish");
            } finally {
                start.countDown();
                for (Thread writer : writers) {
                    if (writer.isAlive()) writer.interrupt();
                    writer.join(5000);
                    require(!writer.isAlive(), "writer stopped before fixture cleanup");
                }
            }
            if (!errors.isEmpty()) throw new AssertionError("concurrent SQLite writer failed", errors.peek());
            totals(f.db, "concurrent-book", "reading_time", "book_id", 90, 1);
            totals(f.db, mediaId, "media_time", "source_id", 90, 1);
        }
    }

    private void changedPayload() throws Exception {
        try (Fixture f = fixture()) {
            seedBook(f.db, "book"); seedBook(f.db, "other-book");
            ReadingStatsStore store = store(f.db, DAY);
            store.recordBookEvent(event("fixed-book", "book", DAY, ReadingLedger.Kind.TEXT, 90));
            for (ReadingLedger.Segment changed : new ReadingLedger.Segment[]{
                    event("fixed-book", "book", DAY, ReadingLedger.Kind.TEXT, 91),
                    event("fixed-book", "other-book", DAY, ReadingLedger.Kind.TEXT, 90),
                    event("fixed-book", "book", "2026-12-05", ReadingLedger.Kind.TEXT, 90),
                    event("fixed-book", "book", DAY, ReadingLedger.Kind.AUDIO, 90)}) {
                conflict(() -> store.recordBookEvent(changed));
            }
            String mediaId = MediaAttribution.id(ReadingLedger.Kind.AUDIO, "media");
            store.recordMediaEvent("media", "Audio", event("fixed-media", mediaId, DAY, ReadingLedger.Kind.AUDIO, 90));
            conflict(() -> store.recordMediaEvent("media", "Audio", event("fixed-media", mediaId, DAY, ReadingLedger.Kind.AUDIO, 91)));
            conflict(() -> store.recordMediaEvent("media", "Audio", event("fixed-media", mediaId, "2026-12-05", ReadingLedger.Kind.AUDIO, 90)));
            String otherId = MediaAttribution.id(ReadingLedger.Kind.AUDIO, "other-media");
            conflict(() -> store.recordMediaEvent("other-media", "Audio", event("fixed-media", otherId, DAY, ReadingLedger.Kind.AUDIO, 90)));
            String comicId = MediaAttribution.id(ReadingLedger.Kind.COMIC, "media");
            conflict(() -> store.recordMediaEvent("media", "Comic", event("fixed-media", comicId, DAY, ReadingLedger.Kind.COMIC, 90)));
            totals(f.db, "book", "reading_time", "book_id", 90, 1);
            totals(f.db, mediaId, "media_time", "source_id", 90, 1);
            eq(0, scalar(f.db, "SELECT COUNT(*) FROM reading_time WHERE book_id='other-book'"), "conflict has no new aggregate");
            eq(1, scalar(f.db, "SELECT COUNT(*) FROM media_sources"), "conflict has no new source");
        }
    }

    private void crossDayRetry() throws Exception {
        try (Fixture f = fixture()) {
            seedBook(f.db, "book");
            ReadingStatsStore first = store(f.db, DAY);
            first.addSeconds("book", 90, ReadingLedger.Kind.TEXT, 7L);
            first.addMediaSeconds(ReadingLedger.Kind.AUDIO, "media", "Audio", 90, 7L);
            String mediaId = MediaAttribution.id(ReadingLedger.Kind.AUDIO, "media");
            f.db.close();
            f.db = SQLiteDatabase.openDatabase(f.file.getAbsolutePath(), null, SQLiteDatabase.OPEN_READWRITE);
            f.db.setForeignKeyConstraintsEnabled(true);
            ReadingStatsStore retry = store(f.db, "2026-12-05");
            retry.addSeconds("book", 90, ReadingLedger.Kind.TEXT, 7L);
            retry.addMediaSeconds(ReadingLedger.Kind.AUDIO, "media", "Audio", 90, 7L);
            totals(f.db, "book", "reading_time", "book_id", 90, 1);
            totals(f.db, mediaId, "media_time", "source_id", 90, 1);
            eq(2, scalar(f.db, "SELECT COUNT(*) FROM reading_sessions WHERE day=?", DAY), "first day persists across reopen");
            eq(0, scalar(f.db, "SELECT COUNT(*) FROM reading_sessions WHERE day='1970-01-01'"), "elapsed token is not wall clock");
            eq(0, scalar(f.db, "SELECT COUNT(*) FROM reading_sessions WHERE day='2026-12-05'"), "retry does not move first day");
            conflict(() -> retry.addSeconds("book", 91, ReadingLedger.Kind.TEXT, 7L));
        }
    }

    private void rollbackOnFailure() throws Exception {
        try (Fixture f = fixture()) {
            seedBook(f.db, "book");
            ReadingStatsStore store = store(f.db, DAY);
            f.db.execSQL("CREATE TRIGGER reject_book_aggregate BEFORE INSERT ON reading_time BEGIN SELECT RAISE(ABORT,'qa aggregate failure'); END");
            sqlFailure(() -> store.recordBookEvent(event("rollback-book", "book", DAY, ReadingLedger.Kind.TEXT, 90)));
            eq(0, scalar(f.db, "SELECT COUNT(*) FROM reading_sessions"), "book event rolled back");
            eq(0, scalar(f.db, "SELECT COUNT(*) FROM reading_time"), "book aggregate rolled back");
            f.db.execSQL("DROP TRIGGER reject_book_aggregate");
            require(store.recordBookEvent(event("rollback-book", "book", DAY, ReadingLedger.Kind.TEXT, 90)) == ReadingStatsStore.WriteResult.INSERTED, "book retry after rollback");
            f.db.execSQL("CREATE TRIGGER reject_media_aggregate BEFORE INSERT ON media_time BEGIN SELECT RAISE(ABORT,'qa aggregate failure'); END");
            String mediaId = MediaAttribution.id(ReadingLedger.Kind.COMIC, "rollback-media");
            ReadingLedger.Segment media = event("rollback-media", mediaId, DAY, ReadingLedger.Kind.COMIC, 90);
            sqlFailure(() -> store.recordMediaEvent("rollback-media", "Comic", media));
            eq(0, scalar(f.db, "SELECT COUNT(*) FROM reading_sessions WHERE event_key='rollback-media'"), "media event rolled back");
            eq(0, scalar(f.db, "SELECT COUNT(*) FROM media_sources"), "media source rolled back");
            eq(0, scalar(f.db, "SELECT COUNT(*) FROM media_time"), "media aggregate rolled back");
            f.db.execSQL("DROP TRIGGER reject_media_aggregate");
            require(store.recordMediaEvent("rollback-media", "Comic", media) == ReadingStatsStore.WriteResult.INSERTED, "media retry after rollback");
        }
    }

    private void unknownBook() throws Exception {
        try (Fixture f = fixture()) {
            require(store(f.db, DAY).recordBookEvent(event("missing", "absent", DAY, ReadingLedger.Kind.TEXT, 90))
                    == ReadingStatsStore.WriteResult.IGNORED, "unknown book remains safely ignored");
            eq(0, scalar(f.db, "SELECT COUNT(*) FROM reading_sessions"), "unknown book event rolled back");
            eq(0, scalar(f.db, "SELECT COUNT(*) FROM reading_time"), "unknown book has no aggregate");
        }
    }

    private void legacyDifferences() throws Exception {
        try (Fixture f = fixture()) {
            seedBook(f.db, "legacy-book");
            f.db.execSQL("INSERT INTO reading_time (book_id,day,seconds,created_at) VALUES (?,?,?,?)", new Object[]{"legacy-book", DAY, 300, 1});
            f.db.execSQL("INSERT INTO reading_sessions (event_key,book_id,day,kind,seconds,created_at) VALUES (?,?,?,?,?,?)", new Object[]{"old-key", "legacy-book", DAY, "text", 90, 1});
            f.db.execSQL("INSERT INTO reading_sessions (event_key,book_id,day,kind,seconds,created_at) VALUES (?,?,?,?,?,?)", new Object[]{"orphan-old", "historical-orphan", DAY, "audio", 60, 1});
            f.db.execSQL("INSERT INTO media_sources (id,kind,title,created_at) VALUES ('legacy-media','comic','Legacy',1)");
            f.db.execSQL("INSERT INTO media_time (source_id,day,seconds,created_at) VALUES ('legacy-media',?,120,1)", new Object[]{DAY});
            ReadingStatsStore store = store(f.db, DAY);
            for (int replay = 0; replay < 2; replay++) {
                List<ReadingStatsStore.LedgerDifference> differences = store.ledgerDifferences();
                eq(3, differences.size(), "all historical mismatches reported");
                difference(differences, "legacy-book", 300, 90);
                difference(differences, "legacy-media", 120, 0);
                difference(differences, "historical-orphan", 0, 60);
                try { differences.clear(); throw new AssertionError("diagnostic result must be immutable"); }
                catch (UnsupportedOperationException expected) { }
            }
            eq(300, scalar(f.db, "SELECT seconds FROM reading_time WHERE book_id='legacy-book'"), "legacy total preserved");
            eq(120, scalar(f.db, "SELECT seconds FROM media_time WHERE source_id='legacy-media'"), "legacy media total preserved");
            eq(2, scalar(f.db, "SELECT COUNT(*) FROM reading_sessions"), "legacy events preserved");
        }
    }

    private Fixture fixture() {
        File file = new File(target.getCacheDir(), "stats-reliability-" + UUID.randomUUID() + ".db");
        ownedFiles.add(file);
        SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null);
        try {
            db.setForeignKeyConstraintsEnabled(true);
            LibraryDatabase.get(target).onCreate(db);
            return new Fixture(file, db);
        } catch (Throwable error) { db.close(); throw error; }
    }

    private static ReadingStatsStore store(SQLiteDatabase db, String day) {
        long wallTime = LocalDate.parse(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        return new ReadingStatsStore(db, () -> wallTime);
    }
    private static ReadingLedger.Segment event(String key, String subject, String day, ReadingLedger.Kind kind, long seconds) {
        return new ReadingLedger.Segment(key, subject, day, kind, seconds);
    }
    private static void seedBook(SQLiteDatabase db, String id) {
        db.execSQL("INSERT INTO books (id,title,format,file,added,order_index) VALUES (?,?,?,?,?,?)", new Object[]{id, "QA", "txt", "qa-owned.txt", 1, 0});
    }
    private static void totals(SQLiteDatabase db, String subject, String table, String column, long seconds, long count) {
        eq(seconds, scalar(db, "SELECT COALESCE(SUM(seconds),0) FROM " + table + " WHERE " + column + "=?", subject), "aggregate total");
        eq(count, scalar(db, "SELECT COUNT(*) FROM reading_sessions WHERE book_id=?", subject), "event count");
    }
    private static long scalar(SQLiteDatabase db, String sql, String... args) {
        try (Cursor cursor = db.rawQuery(sql, args)) { return cursor.moveToFirst() ? cursor.getLong(0) : 0; }
    }
    private static void difference(List<ReadingStatsStore.LedgerDifference> rows, String subject, long aggregate, long events) {
        for (ReadingStatsStore.LedgerDifference row : rows) if (subject.equals(row.subjectId)) {
            require(DAY.equals(row.day), "diagnostic day");
            eq(aggregate, row.aggregateSeconds, "diagnostic aggregate"); eq(events, row.eventSeconds, "diagnostic events"); return;
        }
        throw new AssertionError("missing diagnostic subject " + subject);
    }
    private static void conflict(Test test) throws Exception {
        try { test.run(); throw new AssertionError("changed event payload must conflict"); }
        catch (IllegalArgumentException expected) { }
    }
    private static void sqlFailure(Test test) throws Exception {
        try { test.run(); throw new AssertionError("injected aggregate SQL must fail"); }
        catch (SQLiteException expected) { }
    }
    private static final class Fixture implements AutoCloseable {
        final File file;
        SQLiteDatabase db;
        Fixture(File file, SQLiteDatabase db) { this.file = file; this.db = db; }
        @Override public void close() { if (db.isOpen()) db.close(); }
    }
    private void check(String name, Test test) { try { test.run(); passed++; log("PASS " + name); } catch (Throwable error) { fail(name, error); } }
    private void fail(String name, Throwable error) { failed++; log("FAIL " + name + "\n" + android.util.Log.getStackTraceString(error)); }
    private void log(String text) { report.append(text).append('\n'); Bundle result = new Bundle(); result.putString("stream", text + "\n"); sendStatus(0, result); }
    private static void eq(long expected, long actual, String message) { require(expected == actual, message + ": expected=" + expected + " actual=" + actual); }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private interface Test { void run() throws Exception; }
}
