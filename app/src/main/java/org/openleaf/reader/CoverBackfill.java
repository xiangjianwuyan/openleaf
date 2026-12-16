package org.openleaf.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.openleaf.reader.core.BookParser;

/**
 * 补齐缺失封面。book_metadata.cover_name 只在用户手选封面或漫画入库时写入；
 * EPUB/PDF 的封面要等用户逐本打开详情页才会抽取，书库页因此长期没有封面。
 * 这里在后台把缺口补上：只写 cover_name 为空的行，不覆盖用户已选封面。
 */
final class CoverBackfill {
    private static final String TAG = "OpenLeafCover";
    private static final String PREFS = "cover_backfill";
    private static final String ATTEMPTED = "attempted";
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final AtomicBoolean RERUN = new AtomicBoolean(false);
    private static final Object SCHEDULE_LOCK = new Object();
    private static final List<Runnable> CALLBACKS = new ArrayList<>();
    private static final int PDF_MAX_SIDE = 1024;

    private CoverBackfill() { }

    /** 同一进程内只跑一个补齐任务；onChanged 只在确实补出了封面时回调一次。 */
    static void start(Context context, Runnable onChanged) {
        synchronized (SCHEDULE_LOCK) {
            if (onChanged != null) CALLBACKS.add(onChanged);
            if (RUNNING.get()) {
                RERUN.set(true);
                return;
            }
            RUNNING.set(true);
        }
        Context app = context.getApplicationContext();
        if (app == null) app = context;
        Context target = app;
        Thread worker = new Thread(() -> {
            List<Runnable> callbacks = null;
            boolean completed = false;
            try {
                while (true) {
                    RERUN.set(false);
                    run(target);
                    synchronized (SCHEDULE_LOCK) {
                        if (RERUN.getAndSet(false)) continue;
                        RUNNING.set(false);
                        callbacks = new ArrayList<>(CALLBACKS);
                        CALLBACKS.clear();
                        completed = true;
                        break;
                    }
                }
            } catch (Throwable error) {
                Log.w(TAG, "封面补齐中断", error);
            } finally {
                synchronized (SCHEDULE_LOCK) {
                    if (!completed && RUNNING.get()) {
                        RUNNING.set(false);
                        RERUN.set(false);
                    }
                    if (!completed && callbacks == null) {
                        callbacks = new ArrayList<>(CALLBACKS);
                        CALLBACKS.clear();
                    }
                }
                for (Runnable callback : callbacks) {
                    try { callback.run(); }
                    catch (RuntimeException error) { Log.w(TAG, "刷新书库封面状态失败", error); }
                }
            }
        }, "openleaf-cover-backfill");
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();
    }

    private static int run(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Set<String> attempted = new HashSet<>(prefs.getStringSet(ATTEMPTED, Collections.emptySet()));
        List<String> pending = new ArrayList<>();
        SQLiteDatabase db = LibraryDatabase.get(context).getReadableDatabase();
        try (Cursor rows = db.rawQuery(
                "SELECT b.id FROM books b LEFT JOIN book_metadata m ON m.book_id = b.id"
                        + " WHERE (m.cover_name IS NULL OR m.cover_name = '')"
                        + " AND lower(b.format) IN ('epub','pdf')", null)) {
            while (rows.moveToNext()) {
                String id = rows.getString(0);
                // 试过但拿不到封面的书不再重试，否则每次启动都要重算整文件哈希。
                if (!attempted.contains(id)) pending.add(id);
            }
        }
        if (pending.isEmpty()) return 0;

        BookStore store = new BookStore(context);
        BookMetadataStore metadata = new BookMetadataStore(context);
        int added = 0;
        int failed = 0;
        for (String id : pending) {
            String name = null;
            try {
                BookStore.Book book = store.find(id);
                name = extract(context, store, book);
                if (name == null) { attempted.add(id); continue; }
                metadata.setCover(id, name);
                attempted.add(id);
                added++;
            } catch (Exception error) {
                // 单本失败不影响其余：文件缺失、授权失效，或来源本来就没有可用封面。
                failed++;
                Log.w(TAG, "跳过 " + id + "：" + error);
                // 写库失败时把刚生成的封面文件删掉，否则会在 files/covers 里留下没人引用的垃圾。
                if (name != null) CoverFiles.discard(context, name);
            }
        }
        prefs.edit().putStringSet(ATTEMPTED, attempted).apply();
        Log.i(TAG, "封面补齐：待处理 " + pending.size() + "，成功 " + added + "，失败 " + failed);
        return added;
    }

    private static String extract(Context context, BookStore store, BookStore.Book book) throws Exception {
        String format = book.format == null ? "" : book.format.toLowerCase(Locale.ROOT);
        try (BookAccess access = store.open(book)) {
            if ("epub".equals(format)) {
                BookParser.CoverData cover = BookParser.discoverCover(access.file);
                return cover == null ? null : CoverFiles.importBytes(context, cover.bytes);
            }
            if ("pdf".equals(format)) return renderFirstPage(context, access.file);
            return null;
        }
    }

    /** PDF 没有内嵌封面概念，取第一页缩略图；封面长边与 EPUB 导入后的尺寸同量级。 */
    private static String renderFirstPage(Context context, File file) throws IOException {
        try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(descriptor)) {
            if (renderer.getPageCount() < 1) return null;
            try (PdfRenderer.Page page = renderer.openPage(0)) {
                int width = page.getWidth();
                int height = page.getHeight();
                if (width < 1 || height < 1) return null;
                double scale = Math.min(1.0, (double) PDF_MAX_SIDE / Math.max(width, height));
                Bitmap bitmap = Bitmap.createBitmap(
                        Math.max(1, (int) Math.round(width * scale)),
                        Math.max(1, (int) Math.round(height * scale)),
                        Bitmap.Config.ARGB_8888);
                // PdfRenderer 只画内容不画底色；透明底压成 JPEG 会发黑。
                bitmap.eraseColor(Color.WHITE);
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return CoverFiles.saveJpeg(context, bitmap);
            }
        }
    }
}
