package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.CancellationSignal;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipFile;

/** Network-free device regression for the callback-driven comic publication path. */
public final class VeneraCacheInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context app = getTargetContext();
            check("org.openleaf.reader.localreaderqa".equals(app.getPackageName()), "QA package required");
            verifyCache(app);
            result.putString("stream", "PASS Venera cache: 2 ordered PNG pages, distinct cover, key idempotence, failed page rollback\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "FAIL Venera cache:\n" + android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void verifyCache(Context app) throws Exception {
        String work = UUID.randomUUID().toString();
        String origin = "https://fixture.invalid/";
        String cover = origin + "cover.png";
        List<String> pages = List.of(origin + "one.png", origin + "two.png");
        byte[] first = png(0xffff0000), second = png(0xff0000ff), coverPng = png(0xff00ff00);
        JSONObject data = new JSONObject().put("title", "Venera fixture " + work).put("cover", cover)
                .put("chapters", new JSONArray().put(new JSONObject().put("id", "chapter").put("title", "Chapter")));
        MediaSourceClient.Detail detail = new MediaSourceClient.Detail(data, origin, work);
        MediaSourceClient.Chapter chapter = detail.chapters.get(0);
        SourceComicIndex.Key key = new SourceComicIndex.Key("venera-fixture", work, chapter.id);
        SourceComicIndex.Key failKey = new SourceComicIndex.Key("venera-fixture", work + "-fail", chapter.id);
        BookStore store = new BookStore(app);
        CancellationSignal signal = new CancellationSignal();
        Set<String> initialBooks = ids(store);
        Set<String> initialFiles = files(app, "books");
        Set<String> initialStaging = files(app, "downloads");
        BookStore.Book created = null;
        try {
            List<String> requests = new ArrayList<>();
            List<String> progress = new ArrayList<>();
            BookStore.ImportResult imported = SourceComicCache.save(app, key, detail, chapter, signal,
                    (done, total) -> progress.add(done + "/" + total), false, () -> pages,
                    (url, isCover, limit) -> {
                        requests.add(url + ":" + isCover);
                        byte[] payload = isCover ? coverPng : url.equals(pages.get(0)) ? first : second;
                        check(limit >= payload.length, "image callback limit too small");
                        return payload;
                    });
            created = imported.book;
            check(!imported.duplicate && created != null, "first save must publish a new book");
            check(requests.equals(List.of(pages.get(0) + ":false", pages.get(1) + ":false", cover + ":true")), "image order and cover flag");
            check(progress.equals(List.of("1/2", "2/2")), "progress must count pages only");
            File file = store.file(created);
            try (ZipFile zip = new ZipFile(file)) {
                check(zip.size() == 4, "unexpected CBZ entry count");
                assertEntry(zip, "000001.png", first);
                assertEntry(zip, "000002.png", second);
                assertEntry(zip, "cover.png", coverPng);
                check(zip.getEntry("metadata.json") != null, "CBZ metadata missing");
            }
            BookStore.SourceComicSnapshot snapshot = store.sourceComic(key, signal);
            check(snapshot.usable && created.id.equals(snapshot.book.id), "source key did not resolve to imported book");
            BookStore.ImportResult repeat = SourceComicCache.save(app, key, detail, chapter, signal,
                    (done, total) -> { throw new AssertionError("duplicate reported progress"); }, false,
                    () -> { throw new AssertionError("duplicate fetched pages"); },
                    (url, isCover, limit) -> { throw new AssertionError("duplicate fetched an image"); });
            check(repeat.duplicate && repeat.book.id.equals(created.id), "repeat must reuse source mapping");
            Set<String> afterSuccess = new HashSet<>(initialBooks);
            afterSuccess.add(created.id);
            check(ids(store).equals(afterSuccess), "exactly one successful row expected");
            Set<String> afterSuccessFiles = files(app, "books");

            List<String> failureProgress = new ArrayList<>();
            IOException injected = new IOException("fixture second page unavailable");
            try {
                SourceComicCache.save(app, failKey, detail, chapter, signal,
                        (done, total) -> failureProgress.add(done + "/" + total), false, () -> pages,
                        (url, isCover, limit) -> {
                            check(!isCover, "cover must not load after a page failure");
                            if (url.equals(pages.get(1))) throw injected;
                            return first;
                        });
                throw new AssertionError("second page failure unexpectedly succeeded");
            } catch (IOException error) {
                check(error == injected, "test did not reach injected second page failure");
            }
            check(failureProgress.equals(List.of("1/2")), "first page must have been staged before failure");
            BookStore.SourceComicSnapshot failed = store.sourceComic(failKey, signal);
            check(!failed.usable && failed.book == null, "failed key unexpectedly mapped");
            check(ids(store).equals(afterSuccess), "failed save published a book row");
            check(files(app, "books").equals(afterSuccessFiles), "failed save changed published files");
            check(files(app, "downloads").equals(initialStaging), "staged file leaked");
            check(file.isFile(), "failure damaged earlier successful import");
        } finally {
            if (created != null) store.remove(created);
        }
        check(ids(store).equals(initialBooks) && files(app, "books").equals(initialFiles), "QA fixture cleanup incomplete");
    }

    private static Set<String> ids(BookStore store) throws Exception {
        Set<String> values = new HashSet<>();
        for (BookStore.Book book : store.all()) values.add(book.id);
        return values;
    }

    private static Set<String> files(Context app, String directory) {
        File path = new File(app.getFilesDir(), directory);
        if (!path.exists()) return new HashSet<>();
        String[] names = path.list();
        check(names != null, "cannot list QA directory " + directory);
        return new HashSet<>(Arrays.asList(names));
    }

    private static byte[] png(int color) {
        Bitmap bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        try {
            bitmap.eraseColor(color);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out), "fixture PNG encode failed");
            return out.toByteArray();
        } finally {
            bitmap.recycle();
        }
    }

    private static void assertEntry(ZipFile zip, String name, byte[] expected) throws IOException {
        check(zip.getEntry(name) != null, "missing CBZ entry " + name);
        try (InputStream input = zip.getInputStream(zip.getEntry(name))) {
            for (byte value : expected) check(input.read() == (value & 0xff), "incorrect bytes in " + name);
            check(input.read() == -1, "unexpected trailing bytes in " + name);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
