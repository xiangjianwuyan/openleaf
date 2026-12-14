package org.openleaf.reader;

import android.database.*;
import android.os.*;
import android.provider.DocumentsProvider;
import static android.provider.DocumentsContract.Document.*;
import java.io.*;

/** Private temporary SAF tree for the isolated test APK. No roots advertised. */
public final class TransferFixtureProvider extends DocumentsProvider {
    @Override public boolean onCreate() { return true; }
    @Override public Cursor queryRoots(String[] p) { return new MatrixCursor(new String[]{"root_id"}); }
    private File file(String id) throws FileNotFoundException {
        if (!getContext().getPackageName().endsWith(".localreaderqa") ||
                !id.matches("qa-[a-f0-9]+(/(src|dst)(/[A-Za-z0-9_() -]+[.][A-Za-z0-9]+)?)?"))
            throw new FileNotFoundException(id);
        return new File(getContext().getCacheDir(), id);
    }
    @Override public boolean isChildDocument(String p,String c) { return c.startsWith(p+"/"); }
    private void add(MatrixCursor c,String id) throws FileNotFoundException {
        File f = file(id);
        if (!f.exists()) return;
        MatrixCursor.RowBuilder row = c.newRow();
        for (String col:c.getColumnNames()) {
            switch (col) {
                case COLUMN_DISPLAY_NAME: row.add(f.getName()); break;
                case COLUMN_DOCUMENT_ID: row.add(id); break;
                case COLUMN_MIME_TYPE: row.add(f.isDirectory()?MIME_TYPE_DIR:"application/octet-stream"); break;
                case COLUMN_SIZE: row.add(f.length()); break;
                case COLUMN_FLAGS: row.add(FLAG_SUPPORTS_DELETE | FLAG_SUPPORTS_WRITE | FLAG_SUPPORTS_RENAME); break;
                default: row.add(null);
            }
        }
    }
    private MatrixCursor rows(String[] p) {
        return new MatrixCursor(p == null ? new String[]{COLUMN_DOCUMENT_ID,COLUMN_DISPLAY_NAME,COLUMN_MIME_TYPE,COLUMN_SIZE,COLUMN_FLAGS}:p);
    }
    @Override public Cursor queryDocument(String id,String[] p) throws FileNotFoundException {
        MatrixCursor c=rows(p); add(c,id); return c;
    }
    @Override public Cursor queryChildDocuments(String id,String[] p,String sort) throws FileNotFoundException {
        MatrixCursor c=rows(p);
        String[] children=file(id).list();
        if (children!=null) for (String child:children) add(c,id+"/"+child);
        return c;
    }
    @Override public String createDocument(String parent,String mime,String name) throws FileNotFoundException {
        String id=parent+"/"+name;
        try { if (file(id).createNewFile()) return id; }
        catch (IOException e) { throw new FileNotFoundException(e.toString()); }
        throw new FileNotFoundException(id);
    }
    @Override public String renameDocument(String id,String name) throws FileNotFoundException {
        String next=id.substring(0,id.lastIndexOf('/')+1)+name;
        if (file(next).exists() || !file(id).renameTo(file(next))) throw new FileNotFoundException(next);
        return next;
    }
    @Override public void deleteDocument(String id) throws FileNotFoundException {
        if (id.endsWith("/src/keep.txt") || !file(id).delete()) throw new FileNotFoundException(id);
    }
    @Override public ParcelFileDescriptor openDocument(String id,String mode,CancellationSignal signal) throws FileNotFoundException {
        if (mode.contains("w") && id.endsWith("/dst/fail.txt")) throw new FileNotFoundException("write rejected");
        if (mode.equals("r") && id.endsWith("/dst/corrupt.txt")) {
            try (RandomAccessFile r=new RandomAccessFile(file(id),"rw")) { r.write(0); }
            catch (IOException e) { throw new FileNotFoundException(e.toString()); }
        }
        return ParcelFileDescriptor.open(file(id),ParcelFileDescriptor.parseMode(mode));
    }
}
