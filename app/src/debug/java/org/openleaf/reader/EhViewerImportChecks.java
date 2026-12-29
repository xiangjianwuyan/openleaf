/**
 * 文件名：EhViewerImportChecks.java
 * 所属模块：Android debug / 本地漫画导入验收
 * 文件职责：用合成下载库和文档树核对 Venera Next 迁移、取消、重导与来源保留。
 */
package org.openleaf.reader;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** 只读写 debug 提供器中的专用夹具，验证标准表、缺失标签索引以及没有可选列的旧库。 */
final class EhViewerImportChecks {
    static void run(Context isolated, Context provider) throws Exception {
        require(!isolated.getFilesDir().equals(provider.getFilesDir()), "必须使用隔离书库");
        BookStore store = new BookStore(isolated);
        Uri tree = DocumentsContract.buildTreeDocumentUri(BulkFixtureProvider.AUTHORITY, "eh-qa");
        Uri database = DocumentsContract.buildDocumentUri(BulkFixtureProvider.AUTHORITY, "eh-qa/downloads.db");
        File dbFile = BulkFixtureProvider.fixtureFile(provider, "eh-qa/downloads.db");
        Files.createDirectories(dbFile.getParentFile().toPath());
        page(provider, "first", 0xff112233);
        page(provider, "second", 0xff445566);
        page(provider, "nested/third", 0xff778899);
        // 模拟迁移时只带走两张下载表。缺映射的已完成记录要报错，未完成记录不能被计入。
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)) {
            db.execSQL("DROP TABLE IF EXISTS DOWNLOADS");
            db.execSQL("DROP TABLE IF EXISTS DOWNLOAD_LABELS");
            db.execSQL("DROP TABLE IF EXISTS DOWNLOAD_DIRNAME");
            db.execSQL("CREATE TABLE DOWNLOADS(GID INTEGER PRIMARY KEY,TITLE TEXT,TITLE_JPN TEXT,"
                    + "TIME INTEGER,CATEGORY INTEGER,LABEL TEXT,STATE INTEGER)");
            db.execSQL("CREATE TABLE DOWNLOAD_DIRNAME(GID INTEGER PRIMARY KEY,DIRNAME TEXT)");
            db.execSQL("INSERT INTO DOWNLOAD_DIRNAME VALUES(1,'first'),(2,'second'),(3,'nested\\third'),"
                    + "(4,'absent'),(6,'../first'),(7,'empty'),(8,'broken')");
            db.execSQL("INSERT INTO DOWNLOADS VALUES(1,'English','日本語',3000,4,NULL,3),"
                    + "(2,'Second',NULL,2000,2,'Reader''s',3),(3,'Third',NULL,1000,16,'',3),"
                    + "(4,'未完成',NULL,4000,4,NULL,2),(5,'缺少映射',NULL,500,0,'坏组',3),"
                    + "(6,'越界',NULL,400,0,'坏组',3),(7,'无图',NULL,300,0,'坏组',3),"
                    + "(8,'不可读',NULL,200,0,'坏组',3)");
        }
        byte[] before = Files.readAllBytes(dbFile.toPath());
        CancellationSignal signal = new CancellationSignal();
        BookStore.ImportBatch partial = store.importEhViewer(database, tree, signal,
                (name, phase, done, total) -> { if ("Second".equals(name)) signal.cancel(); });
        require(partial.stopped && partial.added == 1 && partial.failures.isEmpty()
                && store.all().size() == 1, "取消第二本没有保留第一本，或漏掉有标签的下载：" + partial.failures);
        BookStore.Book first = store.find(partial.firstBookId);
        require("日本語".equals(first.title) && first.added == 3000
                && store.tags(first.id).equals(Collections.singletonList("MANGA")), "日文书名、时间或分类丢失");
        store.removeTag(first.id, "MANGA");
        BookStore.ImportBatch resumed = store.importEhViewer(database, tree, null, null);
        require(resumed.added == 2 && resumed.duplicates == 1 && resumed.failures.size() == 4
                && resumed.failures.get(0).contains("缺少映射"), "恢复统计不符合实际：" + resumed.failures);
        require(Arrays.equals(before, Files.readAllBytes(dbFile.toPath())), "迁移改变了原始数据库");
        verifyBooks(store);

        // 标签索引只有历史空组、无 TIME 列时，实际下载记录仍是分组真源。
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)) {
            db.execSQL("CREATE TABLE DOWNLOAD_LABELS(LABEL TEXT)");
            db.execSQL("INSERT INTO DOWNLOAD_LABELS VALUES('历史空组')");
            db.execSQL("DELETE FROM DOWNLOADS WHERE GID>3");
            db.execSQL("UPDATE DOWNLOADS SET TIME=12345");
        }
        BookStore.ImportBatch again = store.importEhViewer(database, tree, null, null);
        require(again.duplicates == 3 && again.added == 0 && again.failures.isEmpty(), "重复导入漏书或新增副本");
        verifyBooks(store);

        // 同一目录通过另一份选择器地址重导：三本书和分组关系都必须幂等，分组名称允许用户修改。
        Uri alternate = tree.buildUpon().appendQueryParameter("selection", "second").build();
        Map<String, java.util.List<String>> memberships = store.allBookFolders();
        String defaultId = memberships.get(first.id).get(0);
        store.renameFolder(defaultId, "已整理的漫画");
        BookStore.ImportBatch moved = store.importEhViewer(database, alternate, null, null);
        require(moved.duplicates == 3 && moved.added == 0 && moved.failures.isEmpty()
                && store.allFolders().size() == 3 && memberships.equals(store.allBookFolders()),
                "更换目录地址后重复建组或丢失书籍");
        require(store.allFolders().stream().anyMatch(f -> defaultId.equals(f.id) && "已整理的漫画".equals(f.name)),
                "重导覆盖了用户的分组名称");
        store.renameFolder(defaultId, "(EhViewer)Default");

        // 只有必需列时仍要定位目录。旧库不带分类和时间，不能把已有分类或阅读记录清空。
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)) {
            db.execSQL("DROP TABLE DOWNLOADS");
            db.execSQL("CREATE TABLE DOWNLOADS (GID INTEGER, STATE INTEGER)");
            db.execSQL("INSERT INTO DOWNLOADS VALUES(1,3),(3,3),(4,1)");
        }
        BookStore.ImportBatch minimal = store.importEhViewer(database, tree, null, null);
        require(minimal.duplicates == 2 && minimal.added == 0 && minimal.failures.isEmpty(), "精简下载表无法重导");
        verifyBooks(store);
    }

    private static void verifyBooks(BookStore store) throws Exception {
        Map<String, String> groups = new HashMap<>();
        for (BookStore.Folder folder : store.allFolders()) groups.put(folder.name, folder.id);
        require(groups.size() == 3 && groups.containsKey("EhViewer"), "坏书或空标签产生了空分组：" + groups);
        require(store.all().size() == 3, "书库数量错误");
        for (BookStore.Book book : store.all()) {
            boolean second = "Second".equals(book.title);
            String folder = second ? "(EhViewer)Reader's" : "(EhViewer)Default";
            require(Collections.singletonList(groups.get(folder)).equals(store.allBookFolders().get(book.id)),
                    "分组错误：" + book.title);
            require(store.sources(book.id).isEmpty() && store.file(book).isFile(), "未生成独立副本");
            if ("日本語".equals(book.title)) {
                require(book.added == 3000 && store.tags(book.id).isEmpty(), "重导覆盖了时间或标签");
            } else {
                require((second || "Third".equals(book.title)) && book.added == (second ? 2000 : 1000)
                        && store.tags(book.id).equals(Collections.singletonList(second ? "DOUJINSHI" : "GAMECG")),
                        "默认组或含引号分组的书目信息错误：" + book.title);
            }
        }
    }

    private static void page(Context provider, String directory, int color) throws Exception {
        Bitmap image = Bitmap.createBitmap(24, 32, Bitmap.Config.ARGB_8888);
        image.eraseColor(color);
        try (FileOutputStream out = new FileOutputStream(
                BulkFixtureProvider.fixtureFile(provider, "eh-qa/" + directory + "/1.png"))) {
            require(image.compress(Bitmap.CompressFormat.PNG, 100, out), "生成测试图片失败");
        } finally {
            image.recycle();
        }
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
