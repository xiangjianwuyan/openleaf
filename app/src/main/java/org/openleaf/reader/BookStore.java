package org.openleaf.reader;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.openleaf.reader.core.AutoRead;
import org.openleaf.reader.core.BookParser;
import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.ComicZipNames;
import org.openleaf.reader.core.VeneraComicsFormat;
import java.util.zip.ZipFile;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import static org.openleaf.reader.core.TagIndex.MAX_BOOK_TAGS;
import static org.openleaf.reader.core.TagIndex.normalizeTag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Application-private book files plus transactional SQLite metadata. */
public final class BookStore {
    static {
        // 首次使用 BookStore 即安装 MOBI decoder：导入校验与 ReaderActivity 开书都经此类。
        // so 缺失时 MobiNative 静态块自行吞掉 LinkageError，这里只负责触发加载。
        MobiNative.ensureInstalled();
    }

    public static final long MAX_FILE = org.openleaf.reader.core.BookParser.MAX_IMPORT_BYTES;
    private static final long MAX_TXT_FILE = org.openleaf.reader.core.BookParser.MAX_TXT_BYTES;
    private static final int MAX_LEGACY_INDEX_BYTES = 2 * 1024 * 1024;
    private static final Object MIGRATION_LOCK = new Object();
    private static final String TABLE_BOOKS = "books";
    private static final String TABLE_META = "library_meta";
    private static final String MIGRATION_KEY = "legacy_json_migrated_v1";
    /**
     * 128 KiB: a read() on a SAF descriptor (/proc/self/fd/N or a cache copy of a pipe) costs one
     * call into the provider, so four times larger blocks issue four times fewer calls for the
     * same bytes. The buffer stays small enough not to matter for an import worker's heap.
     */
    private static final int CHUNK_BYTES = 128 * 1024;

    static final class Book {
        String id;
        String title;
        String format;
        String file;
        long added;

        Book(String id, String title, String format, String file, long added) {
            this.id = id;
            this.title = title;
            this.format = format;
            this.file = file;
            this.added = added;
        }
    }

    static final String UNCLASSIFIED = "@unclassified";
    static final class Folder {
        final String id, parentId, name;
        final int bookCount;
        Folder(String id, String parentId, String name, int bookCount) {
            this.id=id;this.parentId=parentId;this.name=name;this.bookCount=bookCount;
        }
    }
    static final class ShelfContents {
        final List<Folder> folders;
        final List<Book> books;
        ShelfContents(List<Folder> folders, List<Book> books) {this.folders=folders;this.books=books;}
    }

    static final class Source {
        final String uri,name;
        Source(String uri,String name){this.uri=uri;this.name=name;}
    }

    static final class ImportResult {
        final Book book;
        final boolean duplicate;

        ImportResult(Book book, boolean duplicate) {
            this.book = book;
            this.duplicate = duplicate;
        }
    }

    /** 每个来源只占一个任务项；结果页按实际提交的作品统计，含部分成功及取消前的提交。 */
    static final class ImportBatch {
        int added, duplicates;
        String firstBookId;
        boolean stopped;
        final List<String> failures = new ArrayList<>();

        void record(ImportResult result) {
            if (result.duplicate) duplicates++; else added++;
            if (firstBookId == null && result.book != null) firstBookId = result.book.id;
        }

        ContentContracts.ItemState state() {
            if (stopped) return ContentContracts.ItemState.PENDING;
            if (!failures.isEmpty()) return ContentContracts.ItemState.FAILED;
            return added > 0 ? ContentContracts.ItemState.DONE : ContentContracts.ItemState.DUPLICATE;
        }
    }

    private final Context context;
    private final LibraryDatabase helper;
    /** Legacy rows have no digest. Index their local files by size so imports hash only candidates. */
    private Map<Long, List<Book>> unverifiedBySize;

    BookStore(Context context) {
        this.context = context.getApplicationContext();
        this.helper = LibraryDatabase.get(this.context);
    }

    /**
     * A one-time transaction copies old library.json metadata into SQLite. The JSON/AtomicFile
     * (including its backup, if openRead restores one) is deliberately never deleted.
     */
    private void ensureMigrated() throws IOException {
        synchronized (MIGRATION_LOCK) {
            SQLiteDatabase db = helper.getWritableDatabase();
            if (migrationDone(db)) return;

            List<Book> legacy = readLegacyIndex();
            db.beginTransaction();
            try {
                if (!migrationDone(db)) {
                    for (int i = 0; i < legacy.size(); i++) {
                        Book b = legacy.get(i);
                        ContentValues values = LibraryDatabase.values(
                                b.id, b.title, b.format, b.file, b.added, null);
                        values.put("order_index", i);
                        long row = db.insertOrThrow(TABLE_BOOKS, null, values);
                        if (row < 0) throw new IOException("无法迁移旧书库索引");
                        LibraryDatabase.writeMediaItemShadow(context, db, values); // 3-B Y-1 双写
                    }
                    ContentValues marker = new ContentValues();
                    marker.put("key", MIGRATION_KEY);
                    marker.put("value", 1);
                    db.insertOrThrow(TABLE_META, null, marker);
                }
                db.setTransactionSuccessful();
            } catch (RuntimeException e) {
                throw new IOException("旧书库迁移失败；原索引和书籍文件已保留", e);
            } finally {
                db.endTransaction();
            }
        }
    }

    private static boolean migrationDone(SQLiteDatabase db) {
        try (Cursor cursor = db.query(TABLE_META, new String[]{"value"}, "key=?",
                new String[]{MIGRATION_KEY}, null, null, null, "1")) {
            return cursor.moveToFirst() && cursor.getInt(0) == 1;
        }
    }

    private List<Book> readLegacyIndex() throws IOException {
        File index = new File(context.getFilesDir(), "library.json");
        File backup = new File(index.getPath() + ".bak");
        AtomicFile atomic = new AtomicFile(index);
        try (InputStream in = atomic.openRead(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            int total = 0;
            while ((count = in.read(buffer)) != -1) {
                if (count > MAX_LEGACY_INDEX_BYTES - total)
                    throw new IOException("旧书库索引超过 2 MiB 上限");
                total += count;
                bytes.write(buffer, 0, count);
            }
            String json = decodeUtf8(bytes.toByteArray());
            JSONArray array = new JSONArray(json);
            List<Book> books = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                JSONObject row = array.getJSONObject(i);
                books.add(new Book(row.getString("id"), row.getString("title"),
                        row.getString("format"), row.getString("file"), row.optLong("added")));
            }
            return books;
        } catch (FileNotFoundException absent) {
            if (!index.exists() && !backup.exists()) return new ArrayList<>();
            throw new IOException("旧书库索引无法读取；请保留应用数据后重试", absent);
        } catch (JSONException malformed) {
            throw new IOException("旧书库索引格式损坏；请保留应用数据，不要覆盖原索引", malformed);
        } catch (SecurityException denied) {
            throw new IOException("旧书库索引没有读取权限；请保留应用数据后重试", denied);
        } catch (CharacterCodingException malformedEncoding) {
            throw new IOException("旧书库索引不是有效 UTF-8；请保留原文件", malformedEncoding);
        }
    }

    private static String decodeUtf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
    }

    List<Book> all() throws IOException {
        ensureMigrated();
        SQLiteDatabase db = helper.getReadableDatabase();
        List<Book> books = new ArrayList<>();
        try (Cursor cursor = db.query(TABLE_BOOKS,
                new String[]{"id", "title", "format", "file", "added"},
                null, null, null, null, "order_index ASC, added DESC, id ASC")) {
            java.util.Map<String, String> mediaTitles = LibraryDatabase.mediaTitles(db);
            while (cursor.moveToNext()) books.add(LibraryDatabase.toBook(db, cursor, mediaTitles));
        }
        return books;
    }

    /** Direct children only. Search/"all books" continues to use all(). */
    ShelfContents shelf(String folderId) throws IOException {
        ensureMigrated();
        SQLiteDatabase db=helper.getReadableDatabase();
        List<Folder> folders=new ArrayList<>();
        List<Book> books=new ArrayList<>();
        boolean top=folderId==null||folderId.isEmpty();
        boolean unclassified=UNCLASSIFIED.equals(folderId);
        if(!top&&!unclassified)requireFolder(db,folderId);
        if(!unclassified){
            String where=top?"f.parent_id IS NULL":"f.parent_id=?";
            try(Cursor cursor=db.rawQuery("SELECT f.id,f.parent_id,COALESCE(f.display_name,f.name),"
                    +"(SELECT COUNT(*) FROM book_folders bf WHERE bf.folder_id=f.id) AS book_count "
                    +"FROM folders f WHERE "+where+" ORDER BY COALESCE(f.display_name,f.name) COLLATE NOCASE,f.id",
                    top?null:new String[]{folderId})){
                while(cursor.moveToNext())folders.add(new Folder(cursor.getString(0),cursor.getString(1),cursor.getString(2),cursor.getInt(3)));
            }
        }
        if(top){
            try(Cursor cursor=db.rawQuery("SELECT COUNT(*) FROM books b WHERE NOT EXISTS "
                    +"(SELECT 1 FROM book_folders bf WHERE bf.book_id=b.id)",null)){
                if(cursor.moveToFirst()&&cursor.getInt(0)>0)
                    folders.add(new Folder(UNCLASSIFIED,null,"未分类",cursor.getInt(0)));
            }
        }else{
            String sql="SELECT b.id,b.title,b.format,b.file,b.added FROM books b ";
            String[] args;
            if(unclassified){
                sql+="WHERE NOT EXISTS (SELECT 1 FROM book_folders bf WHERE bf.book_id=b.id) ";args=null;
            }else{
                sql+="INNER JOIN book_folders bf ON bf.book_id=b.id WHERE bf.folder_id=? ";args=new String[]{folderId};
            }
            try(Cursor cursor=db.rawQuery(sql+"ORDER BY b.order_index ASC,b.added DESC,b.id ASC",args)){
                java.util.Map<String, String> mediaTitles = LibraryDatabase.mediaTitles(db);
                while(cursor.moveToNext())books.add(LibraryDatabase.toBook(db, cursor, mediaTitles));
            }
        }
        return new ShelfContents(folders,books);
    }

    List<Book> booksBelow(String folderId) throws IOException {
        return readFolderBooks(folderId, false);
    }

    List<Book> folderPreview(String folderId) throws IOException {
        return readFolderBooks(folderId, true);
    }

    private List<Book> readFolderBooks(String folderId, boolean preview) throws IOException {
        ensureMigrated();
        SQLiteDatabase db = helper.getReadableDatabase();
        boolean unclassified = UNCLASSIFIED.equals(folderId);
        String tree = "WITH RECURSIVE subtree(id) AS (SELECT ? UNION SELECT f.id FROM folders f JOIN subtree s ON f.parent_id=s.id) ";
        String filter = unclassified ? "NOT EXISTS (SELECT 1 FROM book_folders bf WHERE bf.book_id=b.id)"
                : "b.id IN (SELECT bf.book_id FROM book_folders bf JOIN subtree s ON bf.folder_id=s.id)";
        List<Book> result = new ArrayList<>();
        String sql = (unclassified ? "" : tree) + "SELECT b.id,b.title,b.format,b.file,b.added FROM books b WHERE " + filter
                + " ORDER BY b.added DESC,b.id ASC" + (preview ? " LIMIT 4" : "");
        try (Cursor cursor = db.rawQuery(sql, unclassified ? null : new String[]{folderId})) {
            java.util.Map<String, String> mediaTitles = LibraryDatabase.mediaTitles(db);
            while (cursor.moveToNext()) {
                if (preview) result.add(new Book(cursor.getString(0), cursor.getString(1), cursor.getString(2), "", cursor.getLong(4)));
                else result.add(LibraryDatabase.toBook(db, cursor, mediaTitles));
            }
        }
        return result;
    }

    List<Folder> allFolders() throws IOException {
        ensureMigrated();List<Folder> result=new ArrayList<>();
        try(Cursor cursor=helper.getReadableDatabase().rawQuery("SELECT f.id,f.parent_id,COALESCE(f.display_name,f.name),"
                +"(SELECT COUNT(*) FROM book_folders bf WHERE bf.folder_id=f.id) FROM folders f "
                +"ORDER BY COALESCE(f.display_name,f.name) COLLATE NOCASE,f.id",null)){
            while(cursor.moveToNext())result.add(new Folder(cursor.getString(0),cursor.getString(1),cursor.getString(2),cursor.getInt(3)));
        }
        return result;
    }

    String createFolder(String parentId,String name) throws IOException {
        ensureMigrated();String normalized=validFolderName(name,parentId);SQLiteDatabase db=helper.getWritableDatabase();
        String id="folder:"+UUID.randomUUID();db.beginTransaction();
        try{
            if(parentId!=null)requireFolder(db,parentId);
            requireUniqueName(db,parentId,normalized,null);
            ContentValues values=new ContentValues();values.put("id",id);
            if(parentId==null)values.putNull("parent_id");else values.put("parent_id",parentId);
            values.put("name",normalized);values.put("source_tree","manual:"+UUID.randomUUID());values.put("relative_path","");
            db.insertOrThrow("folders",null,values);db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        return id;
    }

    /** Additive grouping: existing source memberships and physical files stay intact. */
    String groupBooks(String parentId, String name, List<String> bookIds) throws IOException {
        ensureMigrated();
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            ArrayList<String> ids = checkedBooks(db, bookIds);
            if (ids.size() < 2) throw new IOException("至少选择两本不同的书籍");
            String normalized = validFolderName(name, parentId);
            if (parentId != null) requireFolder(db, parentId);
            requireUniqueName(db, parentId, normalized, null);
            String id = "folder:" + UUID.randomUUID();
            ContentValues values = new ContentValues();
            values.put("id", id);
            if (parentId == null) values.putNull("parent_id"); else values.put("parent_id", parentId);
            values.put("name", normalized); values.put("source_tree", "manual:" + UUID.randomUUID());
            values.put("relative_path", "");
            db.insertOrThrow("folders", null, values);
            for (String bookId : ids) linkBook(db, bookId, id);
            db.setTransactionSuccessful();
            return id;
        } finally { db.endTransaction(); }
    }

    void renameFolder(String folderId,String name) throws IOException {
        ensureMigrated();SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();
        try{
            requireFolder(db,folderId);String parent;
            try(Cursor row=db.query("folders",new String[]{"parent_id"},"id=?",new String[]{folderId},null,null,null,"1")){
                if(!row.moveToFirst())throw new IOException("文件夹已不存在");parent=row.getString(0);
            }
            String normalized=validFolderName(name,parent);requireUniqueName(db,parent,normalized,folderId);
            ContentValues values=new ContentValues();values.put("display_name",normalized);
            db.update("folders",values,"id=?",new String[]{folderId});db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }

    private static String validFolderName(String name,String parentId) throws IOException {
        String normalized=name==null?"":name.trim();
        if(normalized.isEmpty()||normalized.length()>80||normalized.equals(".")||normalized.equals("..")
                ||normalized.indexOf('/')>=0||normalized.indexOf('\\')>=0||normalized.indexOf('\0')>=0)
            throw new IOException("名称需为1至80个字符，不能包含斜杠、空名称、. 或 ..");
        if(parentId==null&&normalized.equals("未分类"))throw new IOException("顶层“未分类”为系统保留名称，请换一个名称");
        return normalized;
    }

    private static void requireUniqueName(SQLiteDatabase db,String parentId,String name,String except) throws IOException {
        String where=parentId==null?"parent_id IS NULL":"parent_id=?";
        ArrayList<String> args=new ArrayList<>();if(parentId!=null)args.add(parentId);
        where+=" AND COALESCE(display_name,name)=? COLLATE NOCASE";args.add(name);
        if(except!=null){where+=" AND id<>?";args.add(except);}
        try(Cursor row=db.query("folders",new String[]{"id"},where,args.toArray(new String[0]),null,null,null,"1")){
            if(row.moveToFirst())throw new IOException("当前层已存在同名文件夹，请换一个名称");
        }
    }

    /** Remove metadata only, leaves books and documents untouched. */
    void deleteFolder(String folderId) throws IOException {
        ensureMigrated();SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();
        try{
            requireFolder(db,folderId);
            ArrayList<String> ordered=new ArrayList<>();java.util.HashSet<String> seen=new java.util.HashSet<>();
            ordered.add(folderId);seen.add(folderId);
            for(int i=0;i<ordered.size();i++){
                try(Cursor row=db.query("folders",new String[]{"id"},"parent_id=?",new String[]{ordered.get(i)},null,null,null)){
                    while(row.moveToNext()){String id=row.getString(0);if(seen.add(id))ordered.add(id);}
                }
            }
            for(int i=ordered.size()-1;i>=0;i--){String[] arg={ordered.get(i)};
                db.delete("book_folders","folder_id=?",arg);db.delete("folders","id=?",arg);
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }

    private static ArrayList<String> checkedBooks(SQLiteDatabase db,List<String> bookIds) throws IOException {
        if(bookIds==null||bookIds.isEmpty())throw new IOException("请先选择书籍");
        java.util.LinkedHashSet<String> unique=new java.util.LinkedHashSet<>(bookIds);
        if(unique.size()>10000)throw new IOException("一次最多整理10000本，请分批操作");
        ArrayList<String> result=new ArrayList<>(unique);
        for(String id:result)if(id==null||findById(db,id)==null)throw new IOException("所选书籍已变化，请刷新后重新选择");
        return result;
    }

    void organizeBooks(List<String> bookIds,String destinationFolderId,String fromFolderId,boolean move) throws IOException {
        ensureMigrated();SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();
        try{
            requireFolder(db,destinationFolderId);ArrayList<String> ids=checkedBooks(db,bookIds);
            boolean specific=fromFolderId!=null&&!UNCLASSIFIED.equals(fromFolderId);
            if(specific)requireFolder(db,fromFolderId);
            if(!(move&&specific&&destinationFolderId.equals(fromFolderId))){
                for(String id:ids){
                    if(move){if(specific)db.delete("book_folders","book_id=? AND folder_id=?",new String[]{id,fromFolderId});
                        else db.delete("book_folders","book_id=?",new String[]{id});}
                    linkBook(db,id,destinationFolderId);
                }
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }

    void unfileBooks(List<String> bookIds,String fromFolderId) throws IOException {
        ensureMigrated();SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();
        try{
            ArrayList<String> ids=checkedBooks(db,bookIds);boolean specific=fromFolderId!=null&&!UNCLASSIFIED.equals(fromFolderId);
            if(specific)requireFolder(db,fromFolderId);
            for(String id:ids){if(specific)db.delete("book_folders","book_id=? AND folder_id=?",new String[]{id,fromFolderId});
                else db.delete("book_folders","book_id=?",new String[]{id});}
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }

    /** Create logical source folders. Never resolves or modifies physical storage paths. */
    String ensureImportFolder(Uri sourceTree,String rootName,String relativeDirectory) throws IOException {
        if(sourceTree==null||!"content".equals(sourceTree.getScheme())||sourceTree.getAuthority()==null)
            throw new IOException("来源目录标识无效");
        String path=relativeDirectory==null?"":relativeDirectory;
        if(path.length()>16384||path.startsWith("/")||path.endsWith("/")||path.indexOf('\\')>=0)
            throw new IOException("归档目录必须为合法相对路径");
        String[] segments=path.isEmpty()?new String[0]:path.split("/",-1);
        if(segments.length>DirectoryScanner.MAX_DEPTH)throw new IOException("归档目录层级过深");
        for(String segment:segments)if(segment.isEmpty()||segment.equals(".")||segment.equals(".."))
            throw new IOException("归档目录不能包含空层级、. 或 ..");
        String label=rootName==null||rootName.trim().isEmpty()?"导入文件夹":rootName;
        ensureMigrated();
        SQLiteDatabase db=helper.getWritableDatabase();
        String source=sourceTree.toString(),folderId;
        db.beginTransaction();
        try{
            folderId=ensureFolderRow(db,source,"",null,label);
            String current="";
            for(String segment:segments){
                current=current.isEmpty()?segment:current+"/"+segment;
                folderId=ensureFolderRow(db,source,current,folderId,segment);
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        return folderId;
    }

    /**
     * 该来源目录已入库的根分组名；尚无根分组时返回 null。
     *
     * <p>重试执行器必须用它：{@link #ensureImportFolder} 按 (source_tree, relative_path) 查到既有行时
     * 会把 name 改成传入的 rootName，而首次导入的 rootName 来自 SAF 显示名（"Download"、"Books"…），
     * 不是固定字面量。传字面量会在重试时静默改掉用户的书架分组名。
     */
    String importRootName(Uri sourceTree) {
        if (sourceTree == null || !"content".equals(sourceTree.getScheme())) return null;
        try { ensureMigrated(); } catch (IOException unavailable) { return null; }
        try (Cursor cursor = helper.getReadableDatabase().query("folders", new String[]{"name"},
                "source_tree=? AND relative_path=? AND parent_id IS NULL",
                new String[]{sourceTree.toString(), ""}, null, null, null, "1")) {
            if (cursor.moveToFirst()) {
                String name = cursor.getString(0);
                return name == null || name.trim().isEmpty() ? null : name;
            }
        }
        return null;
    }

    private static String ensureFolderRow(SQLiteDatabase db,String source,String path,String parent,String name){
        try(Cursor cursor=db.query("folders",new String[]{"id","name"},"source_tree=? AND relative_path=?",
                new String[]{source,path},null,null,null,"1")){
            if(cursor.moveToFirst()){
                String id=cursor.getString(0);
                if(!name.equals(cursor.getString(1))){ContentValues label=new ContentValues();label.put("name",name);db.update("folders",label,"id=?",new String[]{id});}
                return id;
            }
        }
        String id="folder:"+UUID.randomUUID();
        ContentValues values=new ContentValues();values.put("id",id);
        if(parent==null)values.putNull("parent_id");else values.put("parent_id",parent);
        values.put("name",name);values.put("source_tree",source);values.put("relative_path",path);
        db.insertOrThrow("folders",null,values);
        return id;
    }

    private static void requireFolder(SQLiteDatabase db,String folderId) throws IOException {
        try(Cursor cursor=db.query("folders",new String[]{"id"},"id=?",new String[]{folderId},null,null,null,"1")){
            if(!cursor.moveToFirst())throw new IOException("归档文件夹不存在，请返回书架重新选择");
        }
    }

    private static void linkBook(SQLiteDatabase db,String bookId,String folderId) throws IOException {
        if(folderId==null)return;
        requireFolder(db,folderId);
        ContentValues values=new ContentValues();values.put("book_id",bookId);values.put("folder_id",folderId);
        db.insertWithOnConflict("book_folders",null,values,SQLiteDatabase.CONFLICT_IGNORE);
    }

    List<String> tags(String bookId) throws IOException {
        ensureMigrated();
        return readTags(helper.getReadableDatabase(), bookId);
    }

    /** Book → folder ids in one query, so the RN shelf can filter by folder without per-book lookups. */
    Map<String, List<String>> allBookFolders() throws IOException {
        ensureMigrated();
        Map<String, List<String>> result = new HashMap<>();
        try (Cursor cursor = helper.getReadableDatabase().query("book_folders",
                new String[]{"book_id", "folder_id"}, null, null, null, null, "book_id, folder_id")) {
            while (cursor.moveToNext()) {
                result.computeIfAbsent(cursor.getString(0), key -> new ArrayList<>()).add(cursor.getString(1));
            }
        }
        return result;
    }

    /** Read labels for the library in one query so shelf search does not issue per-book lookups. */
    Map<String, List<String>> allTags() throws IOException {
        ensureMigrated();
        Map<String, List<String>> result = new HashMap<>();
        try (Cursor cursor = helper.getReadableDatabase().query("book_tags", new String[]{"book_id", "name"},
                null, null, null, null, "book_id,tag_key")) {
            while (cursor.moveToNext()) {
                result.computeIfAbsent(cursor.getString(0), key -> new ArrayList<>()).add(cursor.getString(1));
            }
        }
        return result;
    }

    List<String> addTag(String bookId, String name) throws IOException {
        String label = normalizeTag(name);
        String key = label.toLowerCase(Locale.ROOT);
        ensureMigrated();
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            if (findById(db, bookId) == null) throw new IOException("书籍不存在或已移除");
            boolean exists = false;
            int count = 0;
            try (Cursor cursor = db.query("book_tags", new String[]{"tag_key"}, "book_id=?",
                    new String[]{bookId}, null, null, null)) {
                while (cursor.moveToNext()) {
                    count++;
                    if (key.equals(cursor.getString(0))) exists = true;
                }
            }
            if (!exists) {
                if (count >= MAX_BOOK_TAGS) throw new IOException("每本书最多可添加 24 个标签");
                ContentValues row = new ContentValues();
                row.put("book_id", bookId);
                row.put("tag_key", key);
                row.put("name", label);
                db.insertOrThrow("book_tags", null, row);
            }
            List<String> result = readTags(db, bookId);
            db.setTransactionSuccessful();
            return result;
        } finally { db.endTransaction(); }
    }

    List<String> removeTag(String bookId, String name) throws IOException {
        String key = normalizeTag(name).toLowerCase(Locale.ROOT);
        ensureMigrated();
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("book_tags", "book_id=? AND tag_key=?", new String[]{bookId, key});
            List<String> result = readTags(db, bookId);
            db.setTransactionSuccessful();
            return result;
        } finally { db.endTransaction(); }
    }

    private static List<String> readTags(SQLiteDatabase db, String bookId) {
        List<String> result = new ArrayList<>();
        try (Cursor cursor = db.query("book_tags", new String[]{"name"}, "book_id=?",
                new String[]{bookId}, null, null, "tag_key")) {
            while (cursor.moveToNext()) result.add(cursor.getString(0));
        }
        return result;
    }

    Book find(String id) throws IOException {
        ensureMigrated();
        SQLiteDatabase db = helper.getReadableDatabase();
        try (Cursor cursor = db.query(TABLE_BOOKS,
                new String[]{"id", "title", "format", "file", "added"},
                "id=?", new String[]{id}, null, null, null, "1")) {
            if (cursor.moveToFirst()) return LibraryDatabase.toBook(db, cursor);
        }
        throw new IOException("书籍已移除");
    }

    boolean isReferenced(Book book) throws IOException { return sourceUri(book)!=null; }

    /** 写事务内判定引用书：直接用当前连接查询，不触发 ensureMigrated 嵌套。 */
    private static boolean isReferencedIn(SQLiteDatabase db, String bookId) {
        try (Cursor row = db.query("book_references", new String[]{"source_uri"},
                "book_id=?", new String[]{bookId}, null, null, null, "1")) {
            return row.moveToFirst();
        }
    }

    Uri sourceUri(Book book) throws IOException {
        ensureMigrated();
        try(Cursor row=helper.getReadableDatabase().query("book_references",new String[]{"source_uri"},
                "book_id=?",new String[]{book.id},null,null,null,"1")) {
            return row.moveToFirst()?Uri.parse(row.getString(0)):null;
        }
    }

    Uri comicUri(Book book) throws IOException {
        Uri reference = sourceUri(book);
        return reference != null ? reference : Uri.fromFile(file(book));
    }

    long size(Book book) throws IOException {
        Uri uri=sourceUri(book);
        if(uri==null)return file(book).length();
        try(ParcelFileDescriptor fd=context.getContentResolver().openFileDescriptor(uri,"r")) {
            if(fd==null)throw new IOException("原文件不可用，请重新关联原文件");
            return fd.getStatSize();
        } catch(SecurityException denied) {throw new IOException("原文件授权失效，请重新关联原文件",denied);}
    }

    BookAccess open(Book book) throws IOException {
        Uri uri=sourceUri(book);
        if(uri==null) {
            File local=file(book);
            if(!local.isFile()||!local.canRead())throw new IOException("应用书库副本不存在或不可读");
            return BookAccess.local(local);
        }
        requirePersistentRead(uri);
        BookAccess access=BookAccess.source(context,uri,importLimit(book.format),null);
        boolean handedOff=false;
        try {
            String expected=storedHash(book.id);
            if(expected==null||!expected.equals(hashFile(access.file,null,importLimit(book.format))))
                throw new IOException("原文件内容已变化，请重新导入；旧阅读进度不会套用到新内容");
            handedOff=true;return access;
        } finally {if(!handedOff)access.close();}
    }

    /** 重新计算并写入书文件哈希（在线书重新解析骨架后调用，保持 open() 校验一致）。 */
    void refreshHash(Book book) throws IOException {
        File file = new File(context.getFilesDir(), "books/" + book.file);
        String digest = org.openleaf.reader.core.ContentContracts.toHex(digestSha256(
                java.nio.file.Files.readAllBytes(file.toPath())));
        android.content.ContentValues values = new android.content.ContentValues();
        values.put("sha256", digest);
        helper.getWritableDatabase().update(TABLE_BOOKS, values, "id=?", new String[]{book.id});
    }

    String storedHash(String id) throws IOException {
        try(Cursor row=helper.getReadableDatabase().query(TABLE_BOOKS,new String[]{"sha256"},"id=?",new String[]{id},null,null,null,"1")) {
            if(!row.moveToFirst())throw new IOException("书籍已移除");
            return row.isNull(0)?null:row.getString(0);
        }
    }

    /** 无论复制还是引用，都只接受文档提供器的地址，不从选择结果中打开任意磁盘路径。 */
    private static void requireDocumentUri(Uri uri) throws IOException {
        if(uri==null||!"content".equals(uri.getScheme()))throw new IOException("请通过系统文件选择器授权原文件，不能导入临时路径");
    }

    private void requirePersistentRead(Uri uri) throws IOException {
        requireDocumentUri(uri);
        // The opt-in debug provider is app-owned; fixtures never need a user grant.
        if((context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0
                && (context.getPackageName()+".debugfixtures").equals(uri.getAuthority()))return;
        for(android.content.UriPermission permission:context.getContentResolver().getPersistedUriPermissions()) {
            if(!permission.isReadPermission())continue;
            Uri grant=permission.getUri();
            if(grant.equals(uri))return;
            if(!java.util.Objects.equals(grant.getAuthority(),uri.getAuthority()))continue;
            try {
                if(android.provider.DocumentsContract.isTreeUri(grant)
                        && android.provider.DocumentsContract.isTreeUri(uri)
                        && android.provider.DocumentsContract.getTreeDocumentId(grant).equals(android.provider.DocumentsContract.getTreeDocumentId(uri)))return;
            } catch(IllegalArgumentException notTree) { /* Continue looking for a durable direct grant. */ }
        }
        throw new IOException("未获得原文件的持久读取授权，请在系统选择器中从内部存储或其他支持长期授权的位置重新选择");
    }

    /** 仅单选或多选产生的原位引用需要新授权。目录已持有树授权，副本不占用文档授权名额。 */
    private void retainReferenceRead(Uri uri, Uri tree) throws IOException {
        if (tree != null) return;
        requireDocumentUri(uri);
        try {
            context.getContentResolver().takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException | IllegalArgumentException unavailable) {
            // 提供器可能只允许使用已有授权。入库前仍由 requirePersistentRead 核对实际持有的权限。
        }
    }

    private static boolean referenced(SQLiteDatabase db,String id) {
        try(Cursor row=db.query("book_references",new String[]{"book_id"},"book_id=?",new String[]{id},null,null,null,"1")){return row.moveToFirst();}
    }
    private static void bindReference(SQLiteDatabase db,String id,Uri uri) throws IOException {
        ContentValues row=new ContentValues();row.put("book_id",id);row.put("source_uri",uri.toString());
        if(db.insertWithOnConflict("book_references",null,row,SQLiteDatabase.CONFLICT_REPLACE)<0)
            throw new IOException("无法保存原文件引用，未修改书架");
    }

    File file(Book book) throws IOException {
        if(isReferenced(book))throw new IOException("此书直接引用原文件，请使用 BookStore.open 读取");
        File directory = new File(context.getFilesDir(), "books");
        File result = new File(directory, book.file);
        String canonicalDirectory = directory.getCanonicalPath() + File.separator;
        if (!result.getCanonicalPath().startsWith(canonicalDirectory))
            throw new IOException("书籍路径无效");
        return result;
    }

    /**
     * Index legacy local files by length without reading their contents. Their full SHA-256 digest is
     * computed lazily only when an incoming file has the same length, preserving de-duplication
     * without forcing every import to read the entire existing library first.
     */
    void prepareImport(CancellationSignal cancellation) throws IOException {
        checkCanceled(cancellation);
        ensureMigrated();
        synchronized (this) {
            if (unverifiedBySize != null) return;
            SQLiteDatabase db = helper.getReadableDatabase();
            Map<Long, List<Book>> bySize = new HashMap<>();
            try (Cursor cursor = db.query(TABLE_BOOKS,
                    new String[]{"id", "title", "format", "file", "added"},
                    "sha256 IS NULL", null, null, null, "order_index ASC")) {
                while (cursor.moveToNext()) {
                    checkCanceled(cancellation);
                    Book book = new Book(cursor.getString(0), cursor.getString(1), cursor.getString(2),
                            cursor.getString(3), cursor.getLong(4));
                    if (book.file == null || book.file.isEmpty()) continue;
                    try {
                        File local = file(book);
                        if (!local.isFile() || !local.canRead()) continue;
                        long length = local.length();
                        if (length <= 0 || length > importLimit(book.format)) continue;
                        bySize.computeIfAbsent(length, ignored -> new ArrayList<>()).add(book);
                    } catch (IOException | SecurityException inaccessible) {
                        // Stale or inaccessible legacy rows must not block new imports.
                    }
                }
            }
            unverifiedBySize = bySize;
        }
    }

    /** Compatibility entry point: preserve the old single-item import call site. */
    Book importUri(Uri uri) throws Exception {
        prepareImport(null);
        return importUri(uri, null).book;
    }

    ImportResult importUri(Uri uri, CancellationSignal cancellation) throws Exception {
        return importUri(uri,cancellation,null);
    }

    enum ImportPhase { COPY, VALIDATE, COMIC_PAGES, SAVE }

    interface ImportProgress {
        void onProgress(String name, ImportPhase phase, long bytes, long total);
    }

    static long importLimit(String format) {
        return "txt".equals(format) ? MAX_TXT_FILE : MAX_FILE;
    }

    private static void publish(ImportProgress observer, String name, ImportPhase phase, long bytes, long total) {
        if (observer != null) observer.onProgress(name, phase, bytes, total);
    }

    ImportResult importUri(Uri uri, CancellationSignal cancellation, String folderId) throws Exception {
        return importUri(uri, cancellation, folderId, null);
    }

    ImportResult importUri(Uri uri, CancellationSignal cancellation, String folderId, ImportProgress progress) throws Exception {
        return importUri(uri, cancellation, folderId, progress, null, null);
    }

    /**
     * 批量导入重载：目录扫描已经在同一次 provider 查询里拿到了 _display_name 与格式，
     * 这里直接复用，不再为每个文件重复 query OpenableColumns.DISPLAY_NAME / ContentResolver.getType
     * （逐文件两次额外的 SAF 进程间往返）。
     *
     * @param knownName   扫描得到的文件名（null/空则回退到 provider 查询）
     * @param knownFormat 扫描得到的 txt/epub/pdf（null/空则按扩展名与 MIME 判定）
     */
    ImportResult importUri(Uri uri, CancellationSignal cancellation, String folderId, ImportProgress progress,
                           String knownName, String knownFormat) throws Exception {
        if (uri == null) throw new IOException("没有选择要导入的文件");
        checkCanceled(cancellation);
        ensureMigrated();

        if (folderId != null) requireFolder(helper.getReadableDatabase(), folderId);
        String displayName = knownName == null || knownName.trim().isEmpty()
                ? displayName(uri, cancellation) : knownName;
        if (displayName.toLowerCase(Locale.ROOT).endsWith(".olbook")) return importTagged(uri, cancellation, displayName, progress, true);
        String format = knownFormat == null || knownFormat.trim().isEmpty()
                ? identifyFormat(uri, displayName) : knownFormat.trim().toLowerCase(Locale.ROOT);
        return importReference(uri, displayName, format, cancellation, folderId, progress);
    }

    /** 迁移 EhViewer 已完成的本地下载；数据库和下载目录均由调用方通过系统选择器提供。 */
    ImportBatch importEhViewer(Uri databaseUri, Uri treeUri, CancellationSignal signal,
                               ImportProgress progress) throws Exception {
        checkCanceled(signal);
        ensureMigrated();
        if (databaseUri == null || treeUri == null) throw new IOException("没有选择 EhViewer 数据库或下载目录");
        requireDocumentUri(databaseUri);
        // 数据库和图片都只读一次；保存的是私有 CBZ，不要求提供器授予长期访问权。
        requireDocumentUri(treeUri);
        if (!android.provider.DocumentsContract.isTreeUri(treeUri)) throw new IOException("请选择下载目录");
        return EhViewerImport.run(context, this, databaseUri, treeUri, signal, progress);
    }

    /** 将授权图片目录作为单本漫画入库，并复用现有 CBZ 校验与去重流程。 */
    ImportResult importComicFolder(Uri treeUri, Uri directoryUri, CancellationSignal cancellation, String folderId,
                                   ImportProgress progress, String title) throws Exception {
        return importComicFolder(treeUri, directoryUri, cancellation, folderId, progress, title, null);
    }

    /**
     * EhViewer 迁移入口：除目录本身外保留数据库中的下载时间（毫秒）。
     * 时间只覆盖新建书籍；命中内容去重时继续保留现有书籍的原始时间。
     */
    ImportResult importComicFolder(Uri treeUri, Uri directoryUri, CancellationSignal cancellation, String folderId,
                                   ImportProgress progress, String title, EhViewerImport.Download download) throws Exception {
        if (treeUri == null || directoryUri == null) throw new IOException("没有选择漫画文件夹");
        checkCanceled(cancellation);
        ensureMigrated();
        if (folderId != null) requireFolder(helper.getReadableDatabase(), folderId);
        String displayName = title == null || title.trim().isEmpty() ? "本地漫画" : title.trim();
        File archive = ComicFolderImport.createArchive(context, treeUri, directoryUri, cancellation);
        try {
            // 目录只作为合成输入，不登记为可删除原文件；优先使用清单书名，缺失时回退目录名。
            return importContent(null, displayName, "comic", null, cancellation, folderId, progress,
                    true, false, archive, null, null, download);
        } finally {
            if (archive.exists()) archive.delete();
        }
    }

    /**
     * 文件选择、扫描和任务重试的共同入口。来源可以是一本书、一个图片目录或含多本的归档。
     * 明确的单本调用者继续使用 importUri，绝不把合集的第一本冒充整份文件。
     */
    ImportBatch importSelection(Uri uri, Uri tree, CancellationSignal signal, String folderId,
                                ImportProgress progress, String knownName, String knownFormat) throws Exception {
        checkCanceled(signal);
        if (uri == null) throw new IOException("没有选择文件");
        ImportBatch batch = new ImportBatch();
        String name = knownName == null || knownName.isEmpty() ? displayName(uri, signal) : knownName;
        if (VeneraComicsFormat.FOLDER.equals(knownFormat)) {
            batch.record(importComicFolder(tree, uri, signal, folderId, progress, name));
            return batch;
        }
        boolean manifestPackage = VeneraComicsFormat.isBundleName(name);
        // Next 的合集本身也可以叫 .cbz。先按容器类型探测，再按实际成员决定复制或引用。
        if (!manifestPackage && !"zip".equals(AutoRead.archiveKind(name))) {
            if (!name.toLowerCase(Locale.ROOT).endsWith(".olbook")) retainReferenceRead(uri, tree);
            batch.record(importUri(uri, signal, folderId, progress, name, knownFormat));
            return batch;
        }
        return importArchive(uri, tree, signal, folderId, progress, name, manifestPackage
                ? VeneraComicsImport.Mode.VENERA_X : VeneraComicsImport.Mode.CBZ_COLLECTION, null);
    }

    /** 显式转换才复制图片，普通 EPUB 和 PDF 保留各自的文档阅读路径。 */
    ImportBatch importEpubComic(Uri uri, CancellationSignal signal, ImportProgress progress) throws Exception {
        return importDocumentComic(uri, signal, progress, false);
    }

    ImportBatch importPdfComic(Uri uri, CancellationSignal signal, ImportProgress progress) throws Exception {
        return importDocumentComic(uri, signal, progress, true);
    }

    /** 只提交完整的 CBZ，不把源文档登记为可删除来源，也不需要长期授权。 */
    private ImportBatch importDocumentComic(Uri uri, CancellationSignal signal, ImportProgress progress,
                                             boolean pdf) throws Exception {
        checkCanceled(signal);
        requireDocumentUri(uri);
        ensureMigrated();
        String name = displayName(uri, signal);
        publish(progress, name, ImportPhase.COPY, 0, -1);
        String format = pdf ? "pdf" : "epub";
        if (!name.toLowerCase(Locale.ROOT).endsWith("." + format))
            throw new IOException(pdf ? "请选择 PDF 文件" : "请选择图片型 EPUB 文件");
        File staged = File.createTempFile("openleaf-" + format + "-comic-", ".cbz", context.getCacheDir());
        try {
            try (BookAccess access = BookAccess.source(context, uri, MAX_FILE, signal)) {
                publish(progress, name, ImportPhase.VALIDATE, 0, -1);
                java.util.function.BiConsumer<Integer, Integer> pages =
                        (done, total) -> publish(progress, name, ImportPhase.COMIC_PAGES, done, total);
                if (pdf) PdfComicImport.write(access.descriptor, staged, () -> checkCanceled(signal), pages);
                else EpubComicImport.write(access.file, staged, () -> checkCanceled(signal), pages);
            }
            ImportBatch batch = new ImportBatch();
            batch.record(importContent(null, name, "comic", null, signal, null, progress,
                    true, false, staged, null, null, null));
            return batch;
        } finally {
            if (staged.exists()) staged.delete();
        }
    }

    /** 仅显式分册入口可把图片子目录当作独立作品，普通选择、扫描及历史任务不猜测分册意图。 */
    ImportBatch importImageCollection(Uri uri, CancellationSignal signal, ImportProgress progress) throws Exception {
        return importImageCollection(uri, signal, progress, null);
    }

    /** 仅图片 ZIP 可在工作线程等待本次分册决定，确认后沿用已打开的文档，兼容一次性管道。 */
    ImportBatch importImageCollection(Uri uri, CancellationSignal signal, ImportProgress progress,
                                      VeneraComicsFormat.ImageFolderChoice choice) throws Exception {
        checkCanceled(signal);
        requireDocumentUri(uri);
        String name = displayName(uri, signal);
        if (!name.toLowerCase(Locale.ROOT).endsWith(".zip"))
            throw new IOException("请选择按文件夹存放漫画图片的 ZIP 合集");
        return importArchive(uri, null, signal, null, progress, name, VeneraComicsImport.Mode.IMAGE_FOLDERS, choice);
    }

    private ImportBatch importArchive(Uri uri, Uri tree, CancellationSignal signal, String folderId,
                                      ImportProgress progress, String name, VeneraComicsImport.Mode mode,
                                      VeneraComicsFormat.ImageFolderChoice choice) throws Exception {
        ensureMigrated();
        if (folderId != null) requireFolder(helper.getReadableDatabase(), folderId);
        // 合集会逐本复制，只要求当前能通过提供器打开；外层文档不会成为原件引用。
        ImportBatch batch = new ImportBatch();
        requireDocumentUri(uri);
        publish(progress, name, ImportPhase.COPY, 0, -1);
        try (BookAccess access = BookAccess.source(context, uri, MAX_FILE, signal)) {
            // 外层目录名也可能来自旧版中文压缩工具，分册和单本不能用不同的解码规则。
            try (ZipFile zip = ComicZipNames.open(access.file, context.getCacheDir(), () -> checkCanceled(signal))) {
                VeneraComicsImport source = new VeneraComicsImport(zip, mode, () -> checkCanceled(signal), choice);
                if (!source.comics.isEmpty()) {
                    importComics(source, batch, signal, folderId, progress);
                    return batch;
                }
            }
            // 普通图片 ZIP/CBZ 沿用原位引用，必须先保证重启后仍可读；复用刚打开的文件，避免重读管道。
            retainReferenceRead(uri, tree);
            requirePersistentRead(uri);
            batch.record(importReference(uri, name, "comic", signal, folderId, progress, access));
            return batch;
        }
    }

    /** 每本独立提交。外层 URI 不是书籍本身，不能登记为可重联或删除的原文件。 */
    private void importComics(VeneraComicsImport source, ImportBatch batch, CancellationSignal signal,
                              String folderId, ImportProgress progress) {
        for (VeneraComicsImport.Entry entry : source.comics) {
            File staged = null;
            try {
                checkCanceled(signal);
                publish(progress, entry.title, ImportPhase.VALIDATE, 0, -1);
                staged = source.extractComic(context.getCacheDir(), entry);
                // 只为通过查重的漫画读取包内自选封面。图片不写入 CBZ，换封面不会改变书籍指纹。
                batch.record(importContent(null, entry.title, "comic", null,
                        signal, folderId, progress, true, false, staged, null,
                        new VeneraDetails(source, entry), null));
            } catch (OperationCanceledException canceled) {
                if (signal == null || !signal.isCanceled()) throw canceled;
                batch.stopped = true;
                return;
            } catch (Exception failure) {
                String message = entry.title + "：" + failureMessage(failure);
                batch.failures.add(message.length() <= 400 ? message : message.substring(0, 400) + "…");
            } finally {
                if (staged != null) staged.delete();
            }
        }
    }

    ImportResult importTagged(Uri uri, CancellationSignal cancellation) throws Exception {
        return importTagged(uri, cancellation, "带标签书包", null, true);
    }

    private ImportResult importTagged(Uri uri, CancellationSignal cancellation, String name,
                                      ImportProgress progress, boolean reuseReference) throws Exception {
        checkCanceled(cancellation);
        ensureMigrated();
        publish(progress, name, ImportPhase.COPY, 0, -1);
        try (InputStream input = openInputStream(uri, cancellation)) {
            if (input == null) throw new IOException("无法打开书包");
            try (TaggedBookPackage.Payload payload = TaggedBookPackage.read(input, context.getCacheDir(), () -> checkCanceled(cancellation))) {
                checkCanceled(cancellation);
                for (String label : payload.tags) normalizeTag(label);
                return importContent(null, payload.title, payload.format, payload, cancellation, null, progress,
                        reuseReference, false, null, uri, null, null);
            }
        }
    }

    private ImportResult importReference(Uri uri,String name,String hintedFormat,CancellationSignal cancellation,
                                         String folderId,ImportProgress progress) throws Exception {
        requirePersistentRead(uri);
        publish(progress,name,ImportPhase.COPY,0,-1);
        try(BookAccess access=BookAccess.source(context,uri,importLimit(hintedFormat),cancellation)) {
            return importReference(uri, name, hintedFormat, cancellation, folderId, progress, access);
        }
    }

    /** 已打开的文件句柄由外层负责关闭，兼容不可定位的 SAF 管道。 */
    private ImportResult importReference(Uri uri, String name, String hintedFormat, CancellationSignal cancellation,
                                         String folderId, ImportProgress progress, BookAccess access) throws Exception {
            checkCanceled(cancellation);
            String format=hintedFormat;
            if(format==null) {
                try(InputStream input=new FileInputStream(access.file)) {
                    format=org.openleaf.reader.core.LocalFormatProbe.detect(input);
                }
                checkCanceled(cancellation);
                if(format==null) throw new IOException("无法识别文件格式，请选择受支持的电子书或漫画文件");
            }
            long size=access.descriptor==null?access.file.length():access.descriptor.getStatSize();
            publish(progress,name,ImportPhase.COPY,0,size);
            String hash=hashReference(access.file,cancellation,importLimit(format),name,size,progress);
            String parsedTitle = null;
            org.openleaf.reader.core.ComicFlow.ComicMeta comicMeta = null;
            ComicZipImport comicImport = null;
            boolean coverCommitted = false;
            try {
                boolean comic = "comic".equals(format);
                Book existing = findByHash(helper.getReadableDatabase(), hash);
                if (existing == null) {
                    existing = findLegacyDuplicate(hash, comic, access.file.length(), cancellation);
                }
                if (comic || existing == null) {
                    publish(progress, name, ImportPhase.VALIDATE, 0, -1);
                    if (comic) {
                        if (isRarComic(name)) {
                            comicMeta = org.openleaf.reader.core.ComicFlow.metaFrom(RarArchive.imageEntries(access.file));
                        } else {
                            comicImport = ComicZipImport.prepare(context, access.file, cancellation);
                            comicMeta = comicImport.meta;
                        }
                    } else if ("pdf".equals(format)) {
                        validatePdf(access.file);
                        if (hintedFormat == null) validateDetectedPdf(access.file);
                    } else parsedTitle = BookParser.validateForImport(access.file, format, () -> checkCanceled(cancellation));
                }
                checkCanceled(cancellation);
                publish(progress, name, ImportPhase.SAVE, 0, -1);
                SQLiteDatabase db = helper.getWritableDatabase();
                boolean duplicate;
                db.beginTransaction();
                try {
                    checkCanceled(cancellation);
                    existing = findByHash(db, hash);
                    duplicate = existing != null;
                    if (!duplicate) {
                        String id = UUID.randomUUID().toString();
                        String title = deriveTitle(name, id);
                        if (!"txt".equals(format) && parsedTitle != null && !parsedTitle.trim().isEmpty()
                                && !parsedTitle.equals(access.file.getName())) title = parsedTitle;
                        if (comicImport != null) title = comicImport.info.titleOr(title);
                        existing = new Book(id, title, format, "", System.currentTimeMillis());
                        ContentValues row = LibraryDatabase.values(id, title, format, "", existing.added, hash);
                        if (comicMeta != null) putComicMetadata(row, comicMeta);
                        row.put("order_index", firstOrderIndex(db) - 1);
                        db.insertOrThrow(TABLE_BOOKS, null, row);
                        if (comicImport != null) insertComicDetails(db, id, comicImport);
                        LibraryDatabase.writeMediaItemShadow(context, db, row);
                        bindReference(db, id, uri);
                    } else if (referenced(db, existing.id)) {
                        bindReference(db, existing.id, uri);
                    }
                    applyImportMetadata(db, existing.id, folderId, uri, name, null);
                    checkCanceled(cancellation);
                    db.setTransactionSuccessful();
                } finally { db.endTransaction(); }
                coverCommitted = !duplicate;
                return new ImportResult(existing, duplicate);
            } finally {
                if (!coverCommitted && comicImport != null) CoverFiles.discard(context, comicImport.coverName);
            }
    }

    private static String hashReference(File file,CancellationSignal cancellation,long limit,String name,long size,ImportProgress observer) throws IOException {
        MessageDigest digest=sha256Digest();long total=0,last=android.os.SystemClock.uptimeMillis();
        try(InputStream input=new FileInputStream(file)) {
            byte[] buffer=new byte[CHUNK_BYTES];int n;
            while((n=readChunk(input,buffer,(int)Math.min(buffer.length,limit-total+1),cancellation))!=-1) {
                if(n>limit-total)throw new IOException("原文件超过 "+(limit/1024/1024)+" MiB 上限");
                digest.update(buffer,0,n);total+=n;
                long now=android.os.SystemClock.uptimeMillis();
                if(now-last>=120){publish(observer,name,ImportPhase.COPY,total,size>0&&total<size?size:-1);last=now;}
            }
        }
        if(total==0)throw new IOException("不能导入空文件");
        checkCanceled(cancellation);publish(observer,name,ImportPhase.COPY,total,total);
        return hex(digest.digest());
    }

    /** Import an app-owned download as a durable library copy, never as a SAF reference. */
    ImportResult importDownloadedBook(File source, CancellationSignal cancellation) throws Exception {
        return importDownloadedBook(source, null, cancellation);
    }

    ImportResult importDownloadedBook(File source, String displayName, CancellationSignal cancellation) throws Exception {
        return importDurableCopy(source.getCanonicalFile(), displayName, cancellation, true, true);
    }

    /**
     * Durable-copy ingestion shared by download import and Open With. displayName is passed
     * explicitly: an Open With staged file is named openwith-<uuid>, which must not become the
     * book's title. The URI is always file://, so no content reference is ever persisted.
     * requireOwnCopy controls the downloaded-copy verification; reuseReference independently
     * controls de-dup: downloads stay idempotent (reuse), Open With must own a local copy
     * (never reuse a stale SAF reference book).
     */
    private ImportResult importDurableCopy(File owned, String displayName,
                                           CancellationSignal cancellation,
                                           boolean requireOwnCopy, boolean reuseReference) throws Exception {
        File downloads = new File(context.getFilesDir(), "downloads").getCanonicalFile();
        if (!downloads.equals(owned.getParentFile()) || !owned.isFile())
            throw new IOException("暂存文件不在应用下载目录内或不可用");
        checkCanceled(cancellation);
        ensureMigrated();
        Uri uri = Uri.fromFile(owned);
        String name = displayName == null || displayName.trim().isEmpty() ? owned.getName() : displayName;
        if (name.toLowerCase(Locale.ROOT).endsWith(".olbook")) {
            ImportResult result = importTagged(uri, cancellation, name, null, reuseReference);
            if (result.duplicate && requireOwnCopy) verifyDownloadedDuplicate(result.book, cancellation);
            return result;
        }
        String format = identifyFormat(uri, name);
        if (format == null) {
            try (InputStream input = new FileInputStream(owned)) {
                format = org.openleaf.reader.core.LocalFormatProbe.detect(input);
            }
            if (format == null) throw new IOException("无法识别下载的书籍格式");
            if ("pdf".equals(format)) validateDetectedPdf(owned);
        }
        if ("comic".equals(format) && isRarComic(name)) throw new IOException("下载漫画入库仅支持 CBZ / ZIP");
        // Media-source caching supplies its own chapter title; an Open With filename is only a fallback.
        boolean keepChapterTitle = requireOwnCopy && displayName != null && !displayName.trim().isEmpty();
        ImportResult result = importContent(uri, name, format, null, cancellation, null, null,
                reuseReference, keepChapterTitle, null, uri, null, null);
        if (result.duplicate && requireOwnCopy) verifyDownloadedDuplicate(result.book, cancellation);
        return result;
    }

    /**
     * Import a file opened from another app (ACTION_VIEW / ACTION_SEND). Such URIs carry only a
     * temporary read grant, so requirePersistentRead() cannot pass. Copy the bytes into the
     * app-private downloads directory while the grant is live, then reuse the durable-copy path:
     * importDownloadedBook passes a file:// URI, so applyImportMetadata never stores a source_uri
     * reference and the book survives the grant's death. The staged copy is always removed.
     */
    ImportResult importOpenWithUri(Uri uri, CancellationSignal cancellation) throws Exception {
        if (uri == null) throw new IOException("没有要打开的文件");
        if (!"content".equals(uri.getScheme()))
            throw new IOException("此打开方式不支持，请从文件管理器选择文件");
        checkCanceled(cancellation);
        // Hash legacy books with an empty sha256 first, otherwise importContent's findByHash
        // misses an identical existing book and creates a duplicate (PickerImport does the same).
        prepareImport(cancellation);
        String displayName = displayName(uri, cancellation);
        if (displayName == null || displayName.trim().isEmpty()) displayName = "外部书籍";
        String mime = context.getContentResolver().getType(uri);
        String extension = openWithExtension(displayName, mime);
        if (org.openleaf.reader.core.ComicLibrary.isComic(displayName == null ? "" : displayName))
            throw new IOException("漫画请从「导入本地文件」添加（需要持久授权），暂不支持从外部直接打开");

        File downloads = new File(context.getFilesDir(), "downloads");
        if (!downloads.isDirectory() && !downloads.mkdirs() && !downloads.isDirectory())
            throw new IOException("无法创建导入暂存目录");
        File staged = new File(downloads, "openwith-" + UUID.randomUUID() + extension);
        try {
            long copied = 0;
            try (InputStream input = openInputStream(uri, cancellation);
                 OutputStream output = new java.io.FileOutputStream(staged)) {
                if (input == null) throw new IOException("无法读取所选文件");
                byte[] buffer = new byte[128 * 1024];
                int count;
                long limit = importLimit(extension.equals(".txt") || extension.equals(".md")
                        ? "txt" : extension.equals(".pdf") ? "pdf"
                        : extension.equals(".epub") ? "epub" : null);
                while ((count = readChunk(input, buffer, (int) Math.min(buffer.length, limit - copied + 1),
                        cancellation)) != -1) {
                    copied += count;
                    if (copied > limit) throw new IOException("所选文件超过导入大小上限");
                    output.write(buffer, 0, count);
                }
            }
            if (copied <= 0) throw new IOException("所选文件为空");
            checkCanceled(cancellation);
            // No usable extension from the provider: sniff the staged bytes (epub / pdf).
            if (extension.isEmpty()) {
                try (InputStream input = new FileInputStream(staged)) {
                    String sniffed = org.openleaf.reader.core.LocalFormatProbe.detect(input);
                    if (sniffed == null) throw new IOException("无法识别此文件格式");
                    String ext = "." + sniffed;
                    File renamed = new File(downloads, "openwith-" + UUID.randomUUID() + ext);
                    if (!staged.renameTo(renamed)) throw new IOException("无法整理导入暂存文件");
                    staged = renamed;
                }
            }
            // Open With never deletes a source file, so a duplicate simply opens the existing
            // book; the download-only "durable local copy" check does not apply here.
            // importDurableCopy compares against the canonical downloads dir; filesDir may be a
            // symlinked path (/data/user/0 -> /data/data), so canonicalize like the download path.
            return importDurableCopy(staged.getCanonicalFile(), displayName, cancellation, false, false);
        } finally {
            staged.delete();
        }
    }

    private static String openWithExtension(String displayName, String mime) {
        String lower = displayName == null ? "" : displayName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".epub")) return ".epub";
        if (lower.endsWith(".pdf")) return ".pdf";
        if (lower.endsWith(".txt") || lower.endsWith(".md")) return lower.substring(lower.lastIndexOf('.'));
        if (hasMobiExtension(lower)) return lower.substring(lower.lastIndexOf('.'));
        if ("application/epub+zip".equals(mime)) return ".epub";
        if ("application/pdf".equals(mime)) return ".pdf";
        if ("text/plain".equals(mime)) return ".txt";
        if (isMobiMime(mime)) return ".mobi";
        return "";
    }

    static final class SourceComicSnapshot {
        final Book book;
        final boolean usable;
        SourceComicSnapshot(Book book, boolean usable) {
            this.book = book;
            this.usable = usable;
        }
    }

    java.util.Map<String, Boolean> sourceComicChapters(String source, String work) throws IOException {
        ensureMigrated();
        java.util.Map<String, Boolean> result = new java.util.HashMap<>();
        for (java.util.Map.Entry<String, String> row : SourceComicIndex.chapters(
                helper.getReadableDatabase(), source, work).entrySet()) {
            String name = row.getValue();
            result.put(row.getKey(), name != null && SourceComicIndex.bookIdFromFile(name) != null
                    && new File(context.getFilesDir(), "books/" + name).isFile());
        }
        return result;
    }

    SourceComicSnapshot sourceComic(SourceComicIndex.Key key, CancellationSignal signal) throws IOException {
        checkCanceled(signal);
        ensureMigrated();
        String id = SourceComicIndex.find(helper.getReadableDatabase(), key);
        Book book = id == null ? null : find(id);
        if (book == null) return new SourceComicSnapshot(null, false);
        try {
            verifyDownloadedDuplicate(book, signal);
            return new SourceComicSnapshot(book, true);
        } catch (IOException invalidCopy) {
            checkCanceled(signal);
            return new SourceComicSnapshot(book, false);
        }
    }

    /** Publish a new revision without changing the old row or files until validation succeeds. */
    ImportResult publishSourceComic(SourceComicIndex.Key key, SourceComicSnapshot before, File staged,
                                    String title, CancellationSignal signal) throws Exception {
        String hash = hashFile(staged, signal, importLimit("comic"));
        ComicZipImport comic = ComicZipImport.prepare(context, staged, signal);
        File target = null;
        File retired = null;
        boolean moved = false;
        boolean committed = false;
        boolean adoptedCover = false;
        try {
            File directory = new File(context.getFilesDir(), "books");
            if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
                throw new IOException("无法创建书库目录");
            SQLiteDatabase db = helper.getWritableDatabase();
            db.beginTransaction();
            try {
                checkCanceled(signal);
                String currentId = SourceComicIndex.find(db, key);
                Book current = currentId == null ? null : find(currentId);
                if (before.book == null && current != null) {
                    verifyDownloadedDuplicate(current, signal);
                    return new ImportResult(current, true);
                }
                if (before.book != null && (current == null || !before.book.id.equals(current.id)
                        || !before.book.file.equals(current.file)))
                    throw new IOException("本地章节已发生变化，请重新打开章节列表");
                if (current != null && before.usable && hash.equals(storedHash(current.id))) {
                    verifyDownloadedDuplicate(current, signal);
                    return new ImportResult(current, true);
                }
                String id = current == null ? UUID.randomUUID().toString() : current.id;
                String name = id + "--" + UUID.randomUUID() + ".cbz";
                target = new File(directory, name);
                if (current != null) retired = file(current);
                if (!staged.renameTo(target)) throw new IOException("无法发布漫画归档");
                moved = true;
                Book updated = new Book(id, current == null ? title : current.title,
                        "comic", name, current == null ? System.currentTimeMillis() : current.added);
                ContentValues row = LibraryDatabase.values(id, updated.title, updated.format, name, updated.added, hash);
                row.put("media_type", "comic");
                row.put("page_count", comic.meta.pageCount);
                row.put("cover_entry", comic.meta.coverEntry);
                if (current == null) {
                    row.put("order_index", firstOrderIndex(db) - 1);
                    db.insertOrThrow(TABLE_BOOKS, null, row);
                    insertComicDetails(db, id, comic);
                    adoptedCover = true;
                    SourceComicIndex.insert(db, key, id);
                } else {
                    // Keep existing title, cover and other editable metadata on refresh.
                    db.update(TABLE_BOOKS, row, "id=?", new String[]{id});
                    db.delete("media_items", "path=?", new String[]{current.file});
                }
                LibraryDatabase.writeMediaItemShadow(context, db, row);
                checkCanceled(signal);
                db.setTransactionSuccessful();
                committed = true;
                return new ImportResult(updated, false);
            } finally {
                try { db.endTransaction(); }
                catch (RuntimeException uncertainCommit) {
                    // Do not delete either version if the database commit outcome is unknown.
                    moved = false;
                    retired = null;
                    adoptedCover = true;
                    committed = true;
                    throw uncertainCommit;
                }
            }
        } finally {
            if (moved && !committed) target.delete();
            if (committed && retired != null) retired.delete();
            if (!committed || !adoptedCover) CoverFiles.discard(context, comic.coverName);
        }
    }


    private void verifyDownloadedDuplicate(Book book, CancellationSignal cancellation) throws IOException {
        // A referenced book does not replace the only app-owned copy of a download.
        String expected = storedHash(book.id);
        if (expected == null || isReferenced(book)
                || !expected.equals(hashFile(file(book), cancellation, importLimit(book.format))))
            throw new IOException("同内容书籍没有可验证的本地副本，保留下载文件");
    }

    /** 每册单独携带不参与内容去重的来源信息。只有确认需要新建书籍后，才从仍打开的包里读取封面。 */
    private static final class VeneraDetails {
        final long createdAt;
        final java.util.function.Supplier<byte[]> cover;

        VeneraDetails(VeneraComicsImport source, VeneraComicsImport.Entry entry) {
            createdAt = entry.createdAt;
            cover = () -> source.readCustomCover(entry, CoverFiles.MAX_BYTES);
        }
    }

    /**
     * @param reuseReference 命中同内容书且对方是 SAF 引用书时是否复用。普通导入 / .olbook / 下载入库为 true
     *                       （幂等，下载另有 verifyDownloadedDuplicate 兜底）；Open With 为 false，必须新建
     *                       本地副本，避免打开一条随时失效的 SAF 引用。
     */
    private ImportResult importContent(Uri uri, String displayName, String format, TaggedBookPackage.Payload pack,
                                       CancellationSignal cancellation, String folderId, ImportProgress progress,
                                       boolean reuseReference, boolean keepChapterTitle) throws Exception {
        return importContent(uri, displayName, format, pack, cancellation, folderId, progress,
                reuseReference, keepChapterTitle, null, uri, null, null);
    }

    private ImportResult importContent(Uri uri, String displayName, String format, TaggedBookPackage.Payload pack,
                                       CancellationSignal cancellation, String folderId, ImportProgress progress,
                                       boolean reuseReference, boolean keepChapterTitle, File preparedSource,
                                       Uri metadataSource, VeneraDetails venera,
                                       EhViewerImport.Download download) throws Exception {
        String id = UUID.randomUUID().toString();
        File directory = new File(context.getFilesDir(), "books");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
            throw new IOException("无法创建书库目录");
        // A checked package payload is already an app-private temporary file. Adopt it instead
        // of writing a second full copy; Payload.close() safely tolerates its later rename/delete.
        File staged = pack != null ? pack.file : preparedSource != null
                ? preparedSource : new File(directory, ".import-" + id + ".part");
        boolean comic = "comic".equals(format);
        File committedFile = new File(directory, id + (comic ? ".cbz" : "." + format));
        ComicZipImport comicImport = null;
        boolean committed = false;

        try {
            String sha256;
            if (pack == null && preparedSource != null) {
                sha256 = hashFile(staged, cancellation, importLimit(format));
            } else if (pack == null) {
                publish(progress, displayName, ImportPhase.COPY, 0, -1);
                ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(uri, "r", cancellation);
                if (fd == null) throw new IOException("无法打开所选文件");
                try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
                    long size = fd.getStatSize();
                    if (size > importLimit(format)) throw tooLarge(format);
                    if (size > 0 && size > directory.getUsableSpace())
                        throw new IOException("应用书库剩余空间不足，无法复制此文件");
                    sha256 = copyAndHash(input, staged, format, cancellation, displayName, size, progress);
                }
            } else {
                // The decoder verified these exact private staged bytes while extracting them.
                sha256 = pack.sha256;
            }
            checkCanceled(cancellation);

            Book duplicate = findImportDuplicate(helper.getReadableDatabase(), sha256, comic);
            if (duplicate == null) {
                duplicate = findLegacyDuplicate(sha256, comic, staged.length(), cancellation);
            }
            boolean reuseHit = org.openleaf.reader.core.ImportDedupPolicy.reuseDuplicate(
                    duplicate != null, duplicate != null && isReferenced(duplicate), reuseReference);
            if (reuseHit) {
                publish(progress, displayName, ImportPhase.SAVE, 0, -1);
                SQLiteDatabase duplicateDb=helper.getWritableDatabase();
                duplicateDb.beginTransaction();
                boolean stillReusable = false;
                try{
                    checkCanceled(cancellation);
                    duplicate=findImportDuplicate(duplicateDb,sha256,comic);
                    // 锁内二次判定：并发下命中被换成引用书时不得复用（退回新建本地副本）。
                    stillReusable = org.openleaf.reader.core.ImportDedupPolicy.reuseDuplicate(
                            duplicate != null, duplicate != null && isReferencedIn(duplicateDb, duplicate.id),
                            reuseReference);
                    if (stillReusable) applyImportMetadata(duplicateDb, duplicate.id,
                            download == null ? folderId : downloadFolder(duplicateDb, download, duplicate),
                            metadataSource, displayName, pack);
                    checkCanceled(cancellation);
                    duplicateDb.setTransactionSuccessful();
                }finally{duplicateDb.endTransaction();}
                if(stillReusable && duplicate!=null)return new ImportResult(duplicate,true);
                duplicate=null;
            }

            // 迁移数据库中的书名不是文件名，即使以 .zip 等字样结尾也应原样保留。
            String title = download != null ? download.title : pack == null ? deriveTitle(displayName, id) : pack.title;
            // Deliberately parse outside a SQLite transaction: EPUB parsing can take time.
            checkCanceled(cancellation);
            publish(progress, displayName, ImportPhase.VALIDATE, 0, -1);
            if (comic) {
                comicImport = ComicZipImport.prepare(context, staged, cancellation, venera == null ? null : venera.cover);
                if (!keepChapterTitle && download == null) title = comicImport.info.titleOr(title);
            } else if (!"pdf".equals(format)) {
                String parsedTitle = BookParser.validateForImport(staged, format, () -> checkCanceled(cancellation));
                checkCanceled(cancellation);
                String stagedFallback = staged.getName().replaceFirst("(?i)\\.part$", "");
                if (parsedTitle != null && !parsedTitle.trim().isEmpty()
                        && !parsedTitle.equals(staged.getName())
                        && !parsedTitle.equals(stagedFallback)
                        && !parsedTitle.equals(id)
                        && pack == null && !"txt".equals(format)) {
                    title = parsedTitle;
                }
            } else {
                validatePdf(staged);
                checkCanceled(cancellation);
            }
            if (title.trim().isEmpty()) title = "未命名书籍";

            publish(progress, displayName, ImportPhase.SAVE, 0, -1);
            long sourceTime = download != null ? download.time : venera == null ? 0L : venera.createdAt;
            long created = sourceTime > 0L ? sourceTime : System.currentTimeMillis();
            Book candidate = new Book(id, title, format, committedFile.getName(), created);
            SQLiteDatabase db = helper.getWritableDatabase();
            Book duplicateAfterLock = null;
            db.beginTransaction();
            try {
                checkCanceled(cancellation);
                duplicateAfterLock = findImportDuplicate(db, sha256, comic);
                boolean reuseLocked = org.openleaf.reader.core.ImportDedupPolicy.reuseDuplicate(
                        duplicateAfterLock != null,
                        duplicateAfterLock != null && isReferencedIn(db, duplicateAfterLock.id),
                        reuseReference);
                if (!reuseLocked) {
                    // 没有重复，或命中引用书但本次要求本地副本：新建独立本地书。
                    duplicateAfterLock = null;
                    ContentValues values = LibraryDatabase.values(candidate.id, candidate.title,
                            candidate.format, candidate.file, candidate.added, sha256);
                    values.put("order_index", firstOrderIndex(db) - 1);
                    if (comicImport != null) putComicMetadata(values, comicImport.meta);
                    if (!staged.renameTo(committedFile)) throw new IOException("无法保存已导入文件");
                    db.insertOrThrow(TABLE_BOOKS, null, values);
                    if (comicImport != null) insertComicDetails(db, candidate.id, comicImport,
                            download == null ? null : download.tag);
                    LibraryDatabase.writeMediaItemShadow(context, db, values); // 3-B Y-1 双写
                    checkCanceled(cancellation);
                }
                String storedId=duplicateAfterLock==null?candidate.id:duplicateAfterLock.id;
                applyImportMetadata(db, storedId, download == null ? folderId : downloadFolder(db, download, duplicateAfterLock),
                        metadataSource, displayName, pack);
                checkCanceled(cancellation);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            if (duplicateAfterLock != null) return new ImportResult(duplicateAfterLock, true);
            committed = true;
            return new ImportResult(candidate, false);
        } finally {
            staged.delete();
            if (!committed) {
                if (committedFile.exists()) committedFile.delete();
                if (comicImport != null) CoverFiles.discard(context, comicImport.coverName);
            }
        }
    }

    /**
     * 在线书入库：把从书源抓取的正文写成本地 txt 并登记 books 表，
     * 让 ReaderActivity 的开书、进度锚点、搜索、标注全部自动复用。
     * sha256 去重：同内容已存在时直接返回既有书（幂等）。
     */
    public ImportResult importOnlineText(String title, String text, String sourceUri) throws IOException {
        if (title == null || title.trim().isEmpty()) throw new IOException("在线书缺少标题");
        if (text == null) throw new IOException("在线书正文为空");
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String sha256 = org.openleaf.reader.core.ContentContracts.toHex(digestSha256(bytes));
        File directory = new File(context.getFilesDir(), "books");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
            throw new IOException("无法创建书库目录");
        SQLiteDatabase db = helper.getWritableDatabase();
        Book duplicate = findByHash(db, sha256);
        if (duplicate != null) return new ImportResult(duplicate, true);
        String id = UUID.randomUUID().toString();
        File committed = new File(directory, id + ".txt");
        db.beginTransaction();
        try {
            try (java.io.OutputStream out = new java.io.FileOutputStream(committed)) { out.write(bytes); }
            Book candidate = new Book(id, title.trim(), "txt", committed.getName(), System.currentTimeMillis());
            ContentValues values = LibraryDatabase.values(candidate.id, candidate.title,
                    candidate.format, candidate.file, candidate.added, sha256);
            values.put("order_index", firstOrderIndex(db) - 1);
            db.insertOrThrow(TABLE_BOOKS, null, values);
            LibraryDatabase.writeMediaItemShadow(context, db, values); // 3-B Y-1 双写
            // 绑定来源 URI 供书源追溯（book_references 表）
            try {
                db.execSQL("INSERT OR REPLACE INTO book_references (book_id,source_uri) VALUES (?,?)",
                        new Object[]{id, sourceUri == null ? "" : sourceUri});
            } catch (Exception ignored) { /* 旧库无表时跳过 */ }
            db.setTransactionSuccessful();
            return new ImportResult(candidate, false);
        } finally {
            db.endTransaction();
            if (!committed.exists()) committed.delete();
        }
    }

    private static byte[] digestSha256(byte[] bytes) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static void applyImportMetadata(SQLiteDatabase db, String id, String folderId, Uri uri,
                                            String displayName, TaggedBookPackage.Payload pack) throws IOException {
        linkBook(db, id, folderId);
        if (pack == null) {
            // A private staging path is consumed after import; it is not a recoverable source.
            if (uri != null && "content".equals(uri.getScheme())) rememberSource(db, id, uri, displayName);
            return;
        }
        // Never silently overwrite a different local review on content de-duplication.
        // The incoming review is preserved as an idea instead, grouped by sharer — book — review.
        String localReview = BookMetadataStore.readReview(db, id);
        if (!pack.review.isEmpty() && !localReview.isEmpty() && !pack.review.equals(localReview)) {
            IdeaStore.insert(db, pack.sharer, pack.title, pack.review, id);
        } else if (!pack.review.isEmpty()) BookMetadataStore.saveReview(db, id, pack.review);
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (String tag : readTags(db, id)) keys.add(tag.toLowerCase(Locale.ROOT));
        for (String raw : pack.tags) {
            String label = normalizeTag(raw);
            String key = label.toLowerCase(Locale.ROOT);
            if (!keys.add(key)) continue;
            if (keys.size() > MAX_BOOK_TAGS) throw new IOException("合并后超过每本书 24 个标签的上限，未导入任何标签");
            ContentValues row = new ContentValues();
            row.put("book_id", id);
            row.put("tag_key", key);
            row.put("name", label);
            db.insertOrThrow("book_tags", null, row);
        }
    }

    List<Source> sources(String bookId) throws IOException {
        ensureMigrated();
        List<Source> result=new ArrayList<>();
        try(Cursor cursor=helper.getReadableDatabase().query("book_sources",new String[]{"source_uri","name"},
                "book_id=?",new String[]{bookId},null,null,"name COLLATE NOCASE,source_key")){
            while(cursor.moveToNext())result.add(new Source(cursor.getString(0),cursor.getString(1)));
        }
        return result;
    }

    private static String sourceKey(Uri uri) throws IOException {
        if(uri==null||!"content".equals(uri.getScheme())||uri.getAuthority()==null)
            throw new IOException("原文件必须通过系统文件选择器授权");
        try{return uri.getAuthority()+"|document|"+android.provider.DocumentsContract.getDocumentId(uri);}
        catch(IllegalArgumentException notDocument){return uri.getAuthority()+"|uri|"+uri;}
    }

    private static void rememberSource(SQLiteDatabase db,String bookId,Uri uri,String name) throws IOException {
        String key=sourceKey(uri);
        // One physical document now contains this version. Remove stale links to older content.
        db.delete("book_sources","source_key=? AND book_id<>?",new String[]{key,bookId});
        ContentValues values=new ContentValues();values.put("book_id",bookId);values.put("source_key",key);
        values.put("source_uri",uri.toString());values.put("name",name==null||name.trim().isEmpty()?"原文件":name);
        db.insertWithOnConflict("book_sources",null,values,SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Explicit file-picker selection is verified before it can become a deletion target. */
    void attachSource(String bookId,Uri uri,CancellationSignal cancellation) throws Exception {
        checkCanceled(cancellation);
        Book book=find(bookId);
        requirePersistentRead(uri);
        verifySource(book,uri,cancellation);
        String name=displayName(uri,cancellation);
        checkCanceled(cancellation);
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();
        try{
            if(findById(db,bookId)==null)throw new IOException("书籍已移除");
            rememberSource(db,bookId,uri,name);
            if(referenced(db,bookId))bindReference(db,bookId,uri);
            checkCanceled(cancellation);db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }

    private void verifySource(Book book,Uri uri,CancellationSignal cancellation) throws Exception {
        sourceKey(uri);
        if(!android.provider.DocumentsContract.isDocumentUri(context,uri))
            throw new IOException("该来源不支持文档删除，请通过系统文件选择器重新选择原文件");
        try(Cursor cursor=context.getContentResolver().query(uri,
                new String[]{android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE},null,null,null,cancellation)){
            if(cursor==null||!cursor.moveToFirst())throw new IOException("原文件不存在或当前无法访问");
            if(android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(0)))
                throw new IOException("不能把文件夹作为书籍原文件删除");
        }
        String expected=null;
        SQLiteDatabase db=helper.getReadableDatabase();
        try(Cursor cursor=db.query(TABLE_BOOKS,new String[]{"sha256"},"id=?",new String[]{book.id},null,null,null,"1")){
            if(cursor.moveToFirst())expected=cursor.getString(0);else throw new IOException("书籍已移除");
        }
        if(expected==null||expected.isEmpty())expected=hashFile(file(book),cancellation,MAX_FILE);
        MessageDigest digest=sha256Digest();long total=0;
        try(InputStream input=openInputStream(uri,cancellation)){
            if(input==null)throw new IOException("无法打开原文件，请重新授权");
            byte[] buffer=new byte[CHUNK_BYTES];int count;
            while((count=input.read(buffer))!=-1){
                checkCanceled(cancellation);total+=count;
                if(total>MAX_FILE)throw new IOException("所选原文件超过本书导入时的大小上限，已停止删除");
                digest.update(buffer,0,count);
            }
        }
        checkCanceled(cancellation);
        if(!expected.equals(hex(digest.digest())))throw new IOException("原文件内容与书架副本不同或已经变化，已停止删除；可选择正确文件或仅删除书架副本");
    }

    /** Never removes the library copy. Callers confirm selected sources before invoking this. */
    void deleteSource(String bookId,Source source,CancellationSignal cancellation) throws Exception {
        checkCanceled(cancellation);
        Book book=find(bookId);Uri uri=Uri.parse(source.uri);String key=sourceKey(uri);
        SQLiteDatabase db=helper.getWritableDatabase();
        try(Cursor cursor=db.query("book_sources",new String[]{"source_uri"},"book_id=? AND source_key=?",
                new String[]{bookId,key},null,null,null,"1")){
            if(!cursor.moveToFirst()||!source.uri.equals(cursor.getString(0)))
                throw new IOException("原文件记录已变更，请刷新后重新选择");
        }
        try{
            verifySource(book,uri,cancellation);
            checkCanceled(cancellation);
            if(!android.provider.DocumentsContract.deleteDocument(context.getContentResolver(),uri))
                throw new IOException("文件提供器没有删除原文件，书架副本已保留");
        }catch(SecurityException denied){throw new IOException("没有原文件的删除权限，请点“选择或重新授权原文件”后再试",denied);}
        // After the provider reports success, do not treat a late cancellation as a failed deletion.
        db.delete("book_sources","book_id=? AND source_key=?",new String[]{bookId,key});
    }

    private String displayName(Uri uri, CancellationSignal cancellation) throws IOException {
        String name = null;
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null, cancellation)) {
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        } catch (OperationCanceledException canceled) {
            throw canceled;
        } catch (SecurityException denied) {
            throw new IOException("请通过系统文件选择器授权原文件，当前来源未提供读取权限，请换到内部存储或其他文件提供器重选", denied);
        } catch (RuntimeException providerFailure) {
            throw new IOException("无法读取所选文件名称", providerFailure);
        }
        return name == null ? "" : name;
    }

    private InputStream openInputStream(Uri uri, CancellationSignal cancellation) throws IOException {
        checkCanceled(cancellation);
        ParcelFileDescriptor descriptor = context.getContentResolver()
                .openFileDescriptor(uri, "r", cancellation);
        if (descriptor == null) return null;
        // Check each read, including TaggedBookPackage's transport copy, without replacing the
        // caller-owned CancellationSignal listener. Copy callers already use bounded 32 KiB blocks;
        // avoid an extra read-ahead buffer that could consume bytes beyond a size-limit probe.
        InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(descriptor);
        return new FilterInputStream(input) {
            @Override public int read() throws IOException {
                checkCanceled(cancellation);
                int value = in.read();
                checkCanceled(cancellation);
                return value;
            }
            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                checkCanceled(cancellation);
                int count = in.read(bytes, offset, length);
                checkCanceled(cancellation);
                return count;
            }
        };
    }

    private static String deriveTitle(String displayName, String id) {
        String title = displayName == null ? "" : displayName.trim();
        title = title.replaceFirst("(?i)\\.(txt|epub|pdf|cbz|zip|cbr|rar)$", "").trim();
        return title.isEmpty() ? "未命名书籍" : title;
    }

    private String identifyFormat(Uri uri, String name) throws IOException {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".epub")) return "epub";
        if (lower.endsWith(".pdf")) return "pdf";
        if (lower.endsWith(".txt") || lower.endsWith(".md")) return "txt";
        // MOBI 家族：既有 txt/epub/pdf 分支顺序不动，仅在后面追加。
        if (lower.endsWith(".azw4")) {
            throw new IOException("该格式暂不支持（支持 MOBI / PRC / AZW / AZW3；AZW4 请先转换）。");
        }
        if (hasMobiExtension(lower)) return "mobi";
        // 阶段 2-B：漫画归档走引用模式入库（cbz/zip + Q3 采纳后的 cbr/rar）
        if (org.openleaf.reader.core.ComicLibrary.isComic(name)) return "comic";
        String mime = context.getContentResolver().getType(uri);
        if ("application/pdf".equals(mime)) return "pdf";
        if ("application/epub+zip".equals(mime)) return "epub";
        if ("text/plain".equals(mime)) return "txt";
        if (isMobiMime(mime)) return "mobi";
        return null;
    }

    static boolean hasMobiExtension(String lowerName) {
        return lowerName.endsWith(".mobi") || lowerName.endsWith(".prc")
                || lowerName.endsWith(".azw") || lowerName.endsWith(".azw3");
    }

    static boolean isMobiMime(String mime) {
        return "application/x-mobipocket-ebook".equals(mime) || "application/x-mobi8-ebook".equals(mime)
                || "application/vnd.amazon.ebook".equals(mime);
    }

    private static IOException tooLarge(String format) {
        return new IOException("txt".equals(format) ? "TXT/MD 文件不能超过 " + org.openleaf.reader.core.BookParser.mib(MAX_TXT_FILE)
                : "单个文件不能超过 " + org.openleaf.reader.core.BookParser.mib(MAX_FILE));
    }

    private static String copyAndHash(InputStream input, File destination, String format,
                                      CancellationSignal cancellation, String name, long expected,
                                      ImportProgress progress) throws Exception {
        checkCanceled(cancellation);
        if (input == null) throw new IOException("无法打开所选文件");
        MessageDigest digest = sha256Digest();
        long total = 0;
        long limit = importLimit(format);
        long lastUpdate = progress == null ? 0 : android.os.SystemClock.uptimeMillis();
        publish(progress, name, ImportPhase.COPY, 0, expected);
        try (OutputStream output = new FileOutputStream(destination)) {
            byte[] buffer = new byte[128 * 1024];
            int count;
            while ((count = readChunk(input, buffer, (int) Math.min(buffer.length, limit - total + 1),
                    cancellation)) != -1) {
                if (count > limit - total) throw tooLarge(format);
                digest.update(buffer, 0, count);
                output.write(buffer, 0, count);
                total += count;
                if (progress != null) {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastUpdate >= 120) {
                        lastUpdate = now;
                        publish(progress, name, ImportPhase.COPY, total, expected > total ? expected : -1);
                    }
                }
            }
            output.flush();
        }
        checkCanceled(cancellation);
        if (total == 0) throw new IOException("文件为空");
        publish(progress, name, ImportPhase.COPY, total, total);
        checkCanceled(cancellation);
        return hex(digest.digest());
    }

    /** Bound I/O between cancellation checks; tolerate providers returning zero without spinning. */
    private static int readChunk(InputStream input, byte[] buffer, int length,
                                 CancellationSignal cancellation) throws IOException {
        checkCanceled(cancellation);
        int count = input.read(buffer, 0, length);
        checkCanceled(cancellation);
        if (count != 0) return count;
        int next = input.read();
        checkCanceled(cancellation);
        if (next < 0) return -1;
        buffer[0] = (byte) next;
        return 1;
    }

    private static boolean isRarComic(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".rar") || lower.endsWith(".cbr");
    }

    private static void putComicMetadata(ContentValues row, org.openleaf.reader.core.ComicFlow.ComicMeta meta) {
        row.put("media_type", org.openleaf.reader.core.ComicMigration.MEDIA_COMIC);
        row.put("page_count", meta.pageCount);
        row.put("cover_entry", meta.coverEntry);
    }

    /** 下载标签是逻辑分组，换一份目录授权不应在书架再建一棵同名树。与书籍在同一事务内提交。 */
    private static String downloadFolder(SQLiteDatabase db, EhViewerImport.Download download, Book duplicate) {
        if (duplicate != null) {
            // 旧版把目录 URI 当作来源。只复用这本书已加入的同标签分组，保留用户改名和其他归档；
            // 不按显示名认领手工目录，也不把不同标签的同一本书挡在新分组之外。
            try (Cursor row = db.rawQuery("SELECT f.id FROM book_folders bf JOIN folders f ON f.id=bf.folder_id "
                    + "WHERE bf.book_id=? AND f.relative_path=? AND f.source_tree LIKE 'content://%' LIMIT 1",
                    new String[]{duplicate.id, download.group})) {
                if (row.moveToFirst()) return row.getString(0);
            }
        }
        String source = "import:ehviewer";
        String root = ensureFolderRow(db, source, "", null, "EhViewer");
        return ensureFolderRow(db, source, download.group, root, download.group);
    }

    private static void insertComicDetails(SQLiteDatabase db, String id, ComicZipImport comic) {
        insertComicDetails(db, id, comic, null);
    }

    private static void insertComicDetails(SQLiteDatabase db, String id, ComicZipImport comic, String category) {
        ContentValues details = new ContentValues();
        details.put("book_id", id);
        details.put("cover_name", comic.coverName);
        details.put("author", comic.info.author);
        details.put("description", comic.info.description);
        db.insertOrThrow("book_metadata", null, details);
        // 只在新书事务内写入经书库规则筛选的 Venera 标签。重导不能恢复用户主动移除的标签。
        // 分类和侧车标签共用 24 项上限。书目已满时保留原标签，不在书入库后再单独写一次。
        List<String> labels = comic.tags;
        if (category != null && labels.size() < MAX_BOOK_TAGS && labels.stream().noneMatch(category::equalsIgnoreCase)) {
            labels = new ArrayList<>(labels);
            labels.add(category);
        }
        for (String label : labels) {
            ContentValues tag = new ContentValues();
            tag.put("book_id", id);
            tag.put("tag_key", label.toLowerCase(Locale.ROOT));
            tag.put("name", label);
            db.insertOrThrow("book_tags", null, tag);
        }
    }

    private static void validateDetectedPdf(File file) throws IOException {
        try (ParcelFileDescriptor source = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) {
            ParcelFileDescriptor owned = source.dup();
            android.graphics.pdf.PdfRenderer renderer;
            try {
                renderer = new android.graphics.pdf.PdfRenderer(owned);
            } catch (IOException | RuntimeException invalid) {
                try { owned.close(); } catch (IOException cleanup) { invalid.addSuppressed(cleanup); }
                throw new IOException("无法打开识别出的 PDF（文件可能损坏或需要密码）", invalid);
            }
            try (android.graphics.pdf.PdfRenderer opened = renderer) {
                if (opened.getPageCount() < 1) throw new IOException("识别出的 PDF 没有可读页面");
            }
        }
    }

    private static void validatePdf(File file) throws IOException {
        try (InputStream input = new FileInputStream(file)) {
            byte[] header = new byte[5];
            int offset = 0;
            while (offset < header.length) {
                int read = input.read(header, offset, header.length - offset);
                if (read < 0) throw new IOException("文件不是有效的 PDF");
                offset += read;
            }
            if (!"%PDF-".equals(new String(header, StandardCharsets.US_ASCII)))
                throw new IOException("文件不是有效的 PDF");
        }
    }

    private Book findLegacyDuplicate(String hash, boolean ownedComic, long incomingLength,
                                     CancellationSignal cancellation) throws IOException {
        if (incomingLength <= 0) return null;
        prepareImport(cancellation);
        List<Book> candidates = unverifiedBySize.get(incomingLength);
        if (candidates == null || candidates.isEmpty()) return null;
        SQLiteDatabase db = helper.getWritableDatabase();
        java.util.Iterator<Book> iterator = candidates.iterator();
        while (iterator.hasNext()) {
            checkCanceled(cancellation);
            Book candidate = iterator.next();
            if (ownedComic && !"comic".equals(candidate.format)) continue;
            try {
                File local = file(candidate);
                if (!local.isFile() || local.length() != incomingLength) {
                    iterator.remove();
                    continue;
                }
                String digest = hashFile(local, cancellation, importLimit(candidate.format));
                ContentValues values = new ContentValues();
                values.put("sha256", digest);
                db.update(TABLE_BOOKS, values, "id=? AND sha256 IS NULL", new String[]{candidate.id});
                iterator.remove();
                if (hash.equals(digest)) return candidate;
            } catch (IOException | SecurityException inaccessible) {
                iterator.remove();
                // Keep imports usable when an old local row points at a missing or unreadable file.
            }
        }
        if (candidates.isEmpty()) unverifiedBySize.remove(incomingLength);
        return null;
    }

    private static Book findImportDuplicate(SQLiteDatabase db, String hash, boolean ownedComic) {
        if (!ownedComic) return findByHash(db, hash);
        // A SAF item never replaces a durable copy, even if it sorts before an owned copy.
        try (Cursor cursor = db.query(TABLE_BOOKS,
                new String[]{"id", "title", "format", "file", "added"},
                "sha256=? AND format='comic' AND file<>'' AND NOT EXISTS "
                        + "(SELECT 1 FROM book_references r WHERE r.book_id=books.id)",
                new String[]{hash}, null, null, "order_index ASC", "1")) {
            return cursor.moveToFirst() ? LibraryDatabase.toBook(db, cursor) : null;
        }
    }

    private static Book findByHash(SQLiteDatabase db, String hash) {
        try (Cursor cursor = db.query(TABLE_BOOKS,
                new String[]{"id", "title", "format", "file", "added"},
                "sha256=?", new String[]{hash}, null, null, "order_index ASC", "1")) {
            return cursor.moveToFirst() ? LibraryDatabase.toBook(db, cursor) : null;
        }
    }

    private static long firstOrderIndex(SQLiteDatabase db) {
        try (Cursor cursor = db.rawQuery("SELECT MIN(order_index) FROM books", null)) {
            if (!cursor.moveToFirst() || cursor.isNull(0)) return 0;
            return cursor.getLong(0);
        }
    }

    void remove(Book book) throws Exception {
        removeById(book.id);
    }

    /** 在删除事务内判断缺项；只有确认移除记录后才清掉进度，查询或写入异常由调用方单独报告。 */
    boolean removeById(String id) throws Exception {
        ensureMigrated();
        SQLiteDatabase db=helper.getWritableDatabase();
        db.beginTransaction();
        try{
            Book current=findById(db,id);
            if (current == null) return false;
            File local = referenced(db, id) ? null : file(current);
            if (db.delete(TABLE_BOOKS, "id=?", new String[]{id}) != 1)
                throw new IOException("未能删除书架记录");
            // 先通过数据库约束再删副本；文件删除失败时回滚本条记录和关联数据。
            if (local != null && local.exists() && !local.delete()) {
                throw new IOException("应用内文件删除失败，书架记录与阅读进度已保留");
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        context.getSharedPreferences("reader",Context.MODE_PRIVATE).edit()
                .remove("chapter_"+id).remove("offset_"+id)
                .remove("bottom_"+id).remove("lineFraction_"+id)
                .remove("progress_"+id).remove("opened_"+id).remove("pdf_page_"+id).remove("pdf_count_"+id).apply();
        return true;
    }

    /** 从粘贴的文本直接创建本地 TXT 书籍并入库，返回新书 id。 */
    Book importPastedText(String title, String content) throws Exception {
        ensureMigrated();
        String safeText = content == null ? "" : content;
        if (safeText.trim().isEmpty()) throw new IOException("文本内容不能为空");
        byte[] bytes = safeText.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_TXT_FILE) throw new IOException("文本内容超过大小上限");
        String safeTitle = title == null ? "" : title.trim();
        if (safeTitle.isEmpty()) {
            String firstLine = safeText.trim().split("\\r?\\n", 2)[0].trim();
            safeTitle = firstLine.isEmpty() ? "粘贴的文本" : (firstLine.length() > 36 ? firstLine.substring(0, 36) : firstLine);
        }
        String id = UUID.randomUUID().toString();
        File directory = new File(context.getFilesDir(), "books");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
            throw new IOException("无法创建书库目录");
        File destination = new File(directory, id + ".txt");
        try (OutputStream output = new FileOutputStream(destination)) {
            output.write(bytes);
        }
        String hash = hashFile(destination, null, MAX_TXT_FILE);
        long now = System.currentTimeMillis();
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues row = LibraryDatabase.values(id, safeTitle, "txt", destination.getName(), now, hash);
            row.put("order_index", firstOrderIndex(db) - 1);
            db.insertOrThrow(TABLE_BOOKS, null, row);
            LibraryDatabase.writeMediaItemShadow(context, db, row);
            db.setTransactionSuccessful();
            return new Book(id, safeTitle, "txt", destination.getName(), now);
        } catch (Exception failure) {
            if (destination.exists()) destination.delete();
            throw failure;
        } finally {
            db.endTransaction();
        }
    }

    void sample() throws Exception {
        ensureMigrated();
        if (context.getSharedPreferences("reader", Context.MODE_PRIVATE)
                .getBoolean("sample_added", false)) return;
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            Book existing = findById(db, "welcome");
            if (existing != null) {
                context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit()
                        .putBoolean("sample_added", true).apply();
                db.setTransactionSuccessful();
                return;
            }
            File directory = new File(context.getFilesDir(), "books");
            if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
                throw new IOException("无法创建书库目录");
            File destination = new File(directory, "welcome.txt");
            try (InputStream input = context.getAssets().open("welcome.txt");
                 OutputStream output = new FileOutputStream(destination)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            }
            String hash = hashFile(destination, null, MAX_TXT_FILE);
            ContentValues row = LibraryDatabase.values("welcome", "从一页开始", "txt",
                    destination.getName(), System.currentTimeMillis(), hash);
            row.put("order_index", firstOrderIndex(db) - 1);
            db.insertOrThrow(TABLE_BOOKS, null, row);
            LibraryDatabase.writeMediaItemShadow(context, db, row); // 3-B Y-1 双写
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit()
                    .putBoolean("sample_added", true).apply();
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static Book findById(SQLiteDatabase db, String id) {
        try (Cursor cursor = db.query(TABLE_BOOKS,
                new String[]{"id", "title", "format", "file", "added"},
                "id=?", new String[]{id}, null, null, null, "1")) {
            return cursor.moveToFirst() ? LibraryDatabase.toBook(db, cursor) : null;
        }
    }

    private static String hashFile(File file, CancellationSignal cancellation, long maxBytes)
            throws IOException {
        checkCanceled(cancellation);
        MessageDigest digest = sha256Digest();
        long total = 0;
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[CHUNK_BYTES];
            int count;
            while ((count = readChunk(input, buffer,
                    (int) Math.min(buffer.length, maxBytes - total + 1), cancellation)) != -1) {
                if (count > maxBytes - total) throw new IOException("本地书籍文件超过哈希处理上限");
                total += count;
                digest.update(buffer, 0, count);
            }
        }
        checkCanceled(cancellation);
        return hex(digest.digest());
    }

    private static MessageDigest sha256Digest() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IOException("此设备不支持 SHA-256", impossible);
        }
    }

    private static String hex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        final char[] alphabet = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xff;
            chars[i * 2] = alphabet[value >>> 4];
            chars[i * 2 + 1] = alphabet[value & 0x0f];
        }
        return new String(chars);
    }

    private static void checkCanceled(CancellationSignal cancellation) {
        if (cancellation != null) cancellation.throwIfCanceled();
    }

    private static String failureMessage(Throwable error) {
        String message = error == null ? null : error.getMessage();
        return message == null || message.trim().isEmpty()
                ? (error == null ? "未知错误" : error.getClass().getSimpleName()) : message;
    }
}
