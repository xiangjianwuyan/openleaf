package org.openleaf.reader;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.openleaf.reader.core.MediaAttribution;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 阅读时长记录与统计。借鉴 KOReader statistics 扩展包的「有操作才计时 + 单页封顶」思想、
 * LightRead readingStats 的连续天数/热力图算法、Anx Reader reading_time 的同书同日累加模型。
 * 由 OpenLeaf 自行实现，SQLite 存储。
 */
public final class ReadingStatsStore {
    static final long MIN_SECONDS = 3;      // 低于 3 秒的停留不计（过滤误触/翻页抖动）
    static final long MAX_SECONDS = 300;    // 单页最多计 300 秒（防止离开设备虚增）
    static final long ACTIVE_DAY_SECONDS = 60; // 当日读满 60 秒才算一个阅读日

    private final SQLiteDatabase database;
    private final WallClock clock;

    interface WallClock { long now(); }
    enum WriteResult { INSERTED, DUPLICATE, IGNORED }

    ReadingStatsStore(Context context) {
        this(LibraryDatabase.get(context).getWritableDatabase(), System::currentTimeMillis);
    }

    /** 测试可注入独立的真实 SQLite 与 wall clock，不接触用户书库。数据库由调用方管理。 */
    ReadingStatsStore(SQLiteDatabase database, WallClock clock) {
        if (database == null || clock == null) throw new IllegalArgumentException("缺少统计存储依赖");
        this.database = database;
        this.clock = clock;
    }

    /**
     * 兼容现有调用方。segmentToken 只用作身份，不推断其时钟类型；首次提交日期由 wall clock 确定，
     * 后续重试沿用已提交行的日期。负 token 无重试保证，每次调用生成独立事件。
     * 跨进程重试的新调用方应持久保存 Segment（包含随机 eventKey 和首次日期）并调用 recordBookEvent。
     */
    void addSeconds(String bookId, long seconds,
                    org.openleaf.reader.core.ReadingLedger.Kind kind, long segmentToken) {
        if (bookId == null || bookId.isEmpty() || seconds < MIN_SECONDS || kind == null) return;
        write(snapshot(bookId, kind, seconds, segmentToken), false, "", true);
    }

    /** 非书媒体保持独立归属，不写有 books 外键的 reading_time。 */
    void addMediaSeconds(org.openleaf.reader.core.ReadingLedger.Kind kind, String mediaKey,
                         String title, long seconds, long segmentToken) {
        if (kind == null || seconds < MIN_SECONDS) return;
        String sourceId = MediaAttribution.id(kind, mediaKey);
        if (sourceId == null) return;
        write(snapshot(sourceId, kind, seconds, segmentToken), true, title, true);
    }

    /** 显式不可变事件入口：调用方保存同一 Segment 重试，任何业务参数变化均报告冲突。 */
    WriteResult recordBookEvent(org.openleaf.reader.core.ReadingLedger.Segment event) {
        return write(event, false, "", false);
    }

    WriteResult recordMediaEvent(String mediaKey, String title,
                                org.openleaf.reader.core.ReadingLedger.Segment event) {
        if (event == null || !java.util.Objects.equals(event.bookId, MediaAttribution.id(event.kind, mediaKey)))
            throw new IllegalArgumentException("媒体事件归属不匹配");
        return write(event, true, title, false);
    }

    /** A caller-owned UUID identifies an immutable window across retries. */
    WriteResult recordWindow(java.util.UUID id, String subject, org.openleaf.reader.core.ReadingLedger.Kind kind,
                             java.util.Map<LocalDate, Long> days, String mediaKey, String title) {
        if (id == null || subject == null || subject.isEmpty() || kind == null || days == null)
            throw new IllegalArgumentException("无效统计时段");
        boolean media = mediaKey != null;
        if (media && !subject.equals(MediaAttribution.id(kind, mediaKey)))
            throw new IllegalArgumentException("媒体事件归属不匹配");
        String prefix = "v3-window:" + id + ":";
        List<org.openleaf.reader.core.ReadingLedger.Segment> parts = new ArrayList<>();
        long total = 0;
        for (var part : new java.util.TreeMap<>(days).entrySet()) {
            Long seconds = part.getValue();
            if (seconds == null || seconds <= 0 || seconds > MAX_SECONDS - total)
                throw new IllegalArgumentException("无效统计时段分片");
            total += seconds;
            parts.add(new org.openleaf.reader.core.ReadingLedger.Segment(prefix + parts.size(), subject,
                    part.getKey().toString(), kind, seconds));
        }
        SQLiteDatabase db = database;
        db.beginTransaction();
        try {
            if (findEvent(db, prefix + "0") != null) {
                for (var part : parts) {
                    var prior = findEvent(db, part.eventKey);
                    if (prior == null || !org.openleaf.reader.core.ReadingLedger.samePayload(prior, part))
                        throw new IllegalArgumentException("统计时段身份冲突");
                }
                if (findEvent(db, prefix + parts.size()) != null)
                    throw new IllegalArgumentException("统计时段分片数量冲突");
                db.setTransactionSuccessful();
                return WriteResult.DUPLICATE;
            }
            if (total < MIN_SECONDS || (!media && !isKnownBook(db, subject))) return WriteResult.IGNORED;
            for (var part : parts) {
                if (writePart(db, part, media, title, false) != WriteResult.INSERTED)
                    throw new IllegalStateException("统计时段存在不完整记录");
            }
            db.setTransactionSuccessful();
            return WriteResult.INSERTED;
        } finally { db.endTransaction(); }
    }

    private org.openleaf.reader.core.ReadingLedger.Segment snapshot(String subjectId,
            org.openleaf.reader.core.ReadingLedger.Kind kind, long seconds, long token) {
        String day = java.time.Instant.ofEpochMilli(clock.now())
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString();
        String key = token >= 0
                ? org.openleaf.reader.core.ReadingLedger.retryEventKey(subjectId, kind, token)
                : "v2:" + java.util.UUID.randomUUID();
        return new org.openleaf.reader.core.ReadingLedger.Segment(key, subjectId, day, kind,
                Math.min(seconds, MAX_SECONDS));
    }

    private WriteResult write(org.openleaf.reader.core.ReadingLedger.Segment event,
                              boolean media, String title, boolean retainFirstDay) {
        validate(event);
        SQLiteDatabase db = database;
        db.beginTransaction();
        try {
            WriteResult result = writePart(db, event, media, title, retainFirstDay);
            if (result != WriteResult.IGNORED) db.setTransactionSuccessful();
            return result;
        } finally { db.endTransaction(); }
    }

    private WriteResult writePart(SQLiteDatabase db, org.openleaf.reader.core.ReadingLedger.Segment event,
                                  boolean media, String title, boolean retainFirstDay) {
            // 先实际插入事件，以唯一约束决定是否首次提交；不能用 SELECT + 无条件累加。
            ContentValues values = new ContentValues();
            values.put("event_key", event.eventKey);
            values.put("book_id", event.bookId);
            values.put("day", event.day);
            values.put("kind", event.kind.key());
            values.put("seconds", event.seconds);
            values.put("created_at", clock.now());
            long inserted = db.insertWithOnConflict("reading_sessions", null, values, SQLiteDatabase.CONFLICT_IGNORE);
            if (inserted == -1L) {
                org.openleaf.reader.core.ReadingLedger.Segment previous = findEvent(db, event.eventKey);
                if (previous == null) throw new IllegalStateException("统计事件插入失败: " + event.eventKey);
                org.openleaf.reader.core.ReadingLedger.Segment replay = retainFirstDay
                        ? new org.openleaf.reader.core.ReadingLedger.Segment(event.eventKey, event.bookId,
                                previous.day, event.kind, event.seconds) : event;
                if (!org.openleaf.reader.core.ReadingLedger.samePayload(previous, replay))
                    throw new IllegalArgumentException("统计事件身份冲突: " + event.eventKey);
                return WriteResult.DUPLICATE;
            }
            // 未知书的事件也随事务回滚，保持既有的安全忽略契约。
            if (!media && !isKnownBook(db, event.bookId)) return WriteResult.IGNORED;
            long now = clock.now();
            if (media) {
                db.execSQL("INSERT INTO media_sources (id,kind,title,created_at) VALUES (?,?,?,?) "
                                + "ON CONFLICT(id) DO UPDATE SET title=excluded.title",
                        new Object[]{event.bookId, event.kind.key(), title == null ? "" : title, now});
                db.execSQL("INSERT INTO media_time (source_id,day,seconds,created_at) VALUES (?,?,?,?) "
                                + "ON CONFLICT(source_id,day) DO UPDATE SET seconds=seconds+excluded.seconds",
                        new Object[]{event.bookId, event.day, event.seconds, now});
            } else {
                db.execSQL("INSERT INTO reading_time (book_id,day,seconds,created_at) VALUES (?,?,?,?) "
                                + "ON CONFLICT(book_id,day) DO UPDATE SET seconds=seconds+excluded.seconds",
                        new Object[]{event.bookId, event.day, event.seconds, now});
            }
            return WriteResult.INSERTED;
    }

    private static void validate(org.openleaf.reader.core.ReadingLedger.Segment event) {
        if (event == null || event.eventKey == null || event.eventKey.isEmpty() || event.eventKey.startsWith("v3-window:")
                || event.bookId == null || event.bookId.isEmpty() || event.kind == null
                || event.day == null || event.seconds < MIN_SECONDS || event.seconds > MAX_SECONDS)
            throw new IllegalArgumentException("无效统计事件");
        if (!LocalDate.parse(event.day).toString().equals(event.day))
            throw new IllegalArgumentException("无效统计日期");
    }

    private static org.openleaf.reader.core.ReadingLedger.Segment findEvent(SQLiteDatabase db, String key) {
        Cursor c = db.query("reading_sessions", new String[]{"book_id", "day", "kind", "seconds"},
                "event_key=?", new String[]{key}, null, null, null, "1");
        try {
            return c.moveToFirst() ? new org.openleaf.reader.core.ReadingLedger.Segment(key,
                    c.getString(0), c.getString(1), parseKind(c.getString(2)), c.getLong(3)) : null;
        } finally { c.close(); }
    }

    /** 只读对账：旧版本可能仅有合计/存在重复累加。报告差额，绝不据 sessions 回写历史合计。 */
    List<LedgerDifference> ledgerDifferences() {
        String aggregates = "SELECT subject,day,SUM(seconds) AS seconds FROM ("
                + "SELECT book_id AS subject,day,seconds FROM reading_time UNION ALL "
                + "SELECT source_id AS subject,day,seconds FROM media_time) GROUP BY subject,day";
        String events = "SELECT book_id AS subject,day,SUM(seconds) AS seconds FROM reading_sessions GROUP BY book_id,day";
        String keys = "SELECT book_id AS subject,day FROM reading_time UNION "
                + "SELECT source_id AS subject,day FROM media_time UNION SELECT book_id AS subject,day FROM reading_sessions";
        List<LedgerDifference> result = new ArrayList<>();
        Cursor c = database.rawQuery("SELECT k.subject,k.day,COALESCE(a.seconds,0),COALESCE(e.seconds,0) FROM ("
                + keys + ") k LEFT JOIN (" + aggregates + ") a ON a.subject=k.subject AND a.day=k.day "
                + "LEFT JOIN (" + events + ") e ON e.subject=k.subject AND e.day=k.day "
                + "WHERE COALESCE(a.seconds,0)<>COALESCE(e.seconds,0) ORDER BY k.day,k.subject", null);
        try {
            while (c.moveToNext()) result.add(new LedgerDifference(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3)));
        } finally { c.close(); }
        return java.util.Collections.unmodifiableList(result);
    }

    static final class LedgerDifference {
        final String subjectId, day;
        final long aggregateSeconds, eventSeconds;
        LedgerDifference(String subjectId, String day, long aggregateSeconds, long eventSeconds) {
            this.subjectId = subjectId;
            this.day = day;
            this.aggregateSeconds = aggregateSeconds;
            this.eventSeconds = eventSeconds;
        }
    }

    /** 按 kind 汇总分列时长（秒）。 */
    Map<org.openleaf.reader.core.ReadingLedger.Kind, Long> totalsByKind() {
        Map<org.openleaf.reader.core.ReadingLedger.Kind, Long> result =
                new java.util.LinkedHashMap<org.openleaf.reader.core.ReadingLedger.Kind, Long>();
        for (org.openleaf.reader.core.ReadingLedger.Kind k : org.openleaf.reader.core.ReadingLedger.Kind.values())
            result.put(k, 0L);
        SQLiteDatabase db = database;
        Cursor c = db.query("reading_sessions", new String[]{"kind", "SUM(seconds)"}, null, null, "kind", null, null);
        try {
            while (c.moveToNext()) {
                org.openleaf.reader.core.ReadingLedger.Kind kind = parseKind(c.getString(0));
                if (kind != null) result.put(kind, c.getLong(1));
            }
        } finally { c.close(); }
        return result;
    }

    /** 该书 id 是否真实存在于 books 表（reading_time 的外键目标）。 */
    private static boolean isKnownBook(SQLiteDatabase db, String bookId) {
        Cursor cursor = db.rawQuery("SELECT 1 FROM books WHERE id=? LIMIT 1", new String[]{bookId});
        try {
            return cursor.moveToFirst();
        } finally {
            cursor.close();
        }
    }

    private static org.openleaf.reader.core.ReadingLedger.Kind parseKind(String value) {
        if (value == null) return null;
        try { return org.openleaf.reader.core.ReadingLedger.Kind.valueOf(value.toUpperCase(java.util.Locale.ROOT)); }
        catch (Exception ignored) { return null; }
    }

    /** 按天汇总（含零阅读的日期返回 0），最多返回 days 天，从 days-1 天前到今天。 */
    Map<String, Long> dailyTotals(int days) {
        Map<String, Long> raw = new LinkedHashMap<>();
        SQLiteDatabase db = database;
        // 总时长必须同时含书与非书媒体，否则「分列合计 > 总时长」——0.20.0 修过的矛盾会重现
        Cursor cursor = db.rawQuery(
                "SELECT day, seconds FROM reading_time "
                        + "UNION ALL SELECT day, seconds FROM media_time", null);
        try {
            while (cursor.moveToNext()) {
                String day = cursor.getString(0);
                raw.put(day, (raw.containsKey(day) ? raw.get(day) : 0L) + cursor.getLong(1));
            }
        } finally {
            cursor.close();
        }
        Map<String, Long> result = new LinkedHashMap<>();
        LocalDate today = LocalDate.now();
        for (int i = days - 1; i >= 0; i--) {
            String day = today.minusDays(i).toString();
            result.put(day, raw.containsKey(day) ? raw.get(day) : 0L);
        }
        return result;
    }

    long totalSeconds() {
        return sum("SELECT COALESCE(SUM(seconds),0) FROM (SELECT seconds FROM reading_time "
                + "UNION ALL SELECT seconds FROM media_time)", null);
    }

    long todaySeconds() {
        String today = LocalDate.now().toString();
        return sum("SELECT COALESCE(SUM(seconds),0) FROM (SELECT seconds FROM reading_time WHERE day=? "
                + "UNION ALL SELECT seconds FROM media_time WHERE day=?)", new String[]{today, today});
    }

    private long sum(String sql, String[] args) {
        SQLiteDatabase db = database;
        Cursor cursor = db.rawQuery(sql, args);
        try {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0L;
        } finally {
            cursor.close();
        }
    }

    /** 连续阅读天数：今天读满则从今天往前数，否则从昨天往前数（今天未读不算中断）。 */
    int streakDays() {
        Map<String, Long> all = dailyTotals(400);
        LocalDate today = LocalDate.now();
        int start = 0;
        Long todayValue = all.get(today.toString());
        if (todayValue == null || todayValue < ACTIVE_DAY_SECONDS) start = 1;
        int streak = 0;
        for (int i = start; i < 400; i++) {
            String day = today.minusDays(i).toString();
            Long value = all.get(day);
            if (value != null && value >= ACTIVE_DAY_SECONDS) streak++;
            else break;
        }
        return streak;
    }

    int activeDays() {
        int count = 0;
        for (long seconds : dailyTotals(400).values()) if (seconds >= ACTIVE_DAY_SECONDS) count++;
        return count;
    }

    /** 清空全部统计：合计表（reading_time）与分列分段表（reading_sessions）必须一起清，否则分列恒留残值。 */
    void clearAll() {
        SQLiteDatabase db = database;
        db.beginTransaction();
        try {
            db.delete("reading_sessions", null, null);
            db.delete("reading_time", null, null);
            db.delete("media_time", null, null);
            db.delete("media_sources", null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** 每本书的累计时长，按降序返回（供统计页书籍榜使用）。 */
    List<BookTime> bookRanking(int limit) {
        List<BookTime> result = new ArrayList<>();
        SQLiteDatabase db = database;
        Cursor cursor = db.rawQuery("SELECT rt.book_id, COALESCE(SUM(rt.seconds),0) AS total, "
                + "COALESCE(b.title, rt.book_id) AS title FROM reading_time rt "
                + "LEFT JOIN books b ON b.id=rt.book_id GROUP BY rt.book_id ORDER BY total DESC LIMIT ?",
                new String[]{String.valueOf(limit)});
        try {
            while (cursor.moveToNext())
                result.add(new BookTime(cursor.getString(0), cursor.getString(2), cursor.getLong(1)));
        } finally {
            cursor.close();
        }
        return result;
    }

    static final class BookTime {
        final String bookId, title;
        final long seconds;
        BookTime(String bookId, String title, long seconds) {
            this.bookId = bookId;
            this.title = title;
            this.seconds = seconds;
        }
    }
}
