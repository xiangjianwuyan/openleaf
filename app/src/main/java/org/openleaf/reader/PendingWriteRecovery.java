package org.openleaf.reader;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;

import org.openleaf.reader.core.ContentContracts;
import org.openleaf.reader.core.PendingWriteReconciler;

import java.io.InputStream;

/** Reconciles evidence from an interrupted save without writing to the document. */
final class PendingWriteRecovery {
    private final Context context;
    private final PendingWriteStore pending;
    private final RevisionStore revisions;

    PendingWriteRecovery(Context context) {
        this.context = context.getApplicationContext();
        pending = new PendingWriteStore(this.context);
        revisions = new RevisionStore(this.context);
    }

    PendingWriteReconciler.Decision recover(PendingWriteStore.Record record) {
        if (PendingWriteStore.isActive(record.id)) return null;
        synchronized (PendingWriteStore.targetLock(record.targetUri)) {
            return recoverLocked(record);
        }
    }

    /** Shared by the editor callback and ReaderActivity so delayed return paths cannot double-register. */
    static void reconcileAfterEditor(Context context, String pendingId) {
        if (pendingId == null) return;
        new PendingWriteRecovery(context).recoverAfterEditor(pendingId);
    }

    private void recoverAfterEditor(String pendingId) {
        PendingWriteStore.Record record = pending.findById(pendingId);
        if (record == null) return;
        synchronized (PendingWriteStore.targetLock(record.targetUri)) {
            if (PendingWriteStore.isActive(record.id)) return;
            recoverLocked(record);
        }
    }

    private PendingWriteReconciler.Decision recoverLocked(PendingWriteStore.Record record) {
        String observed = null;
        try (InputStream in = context.getContentResolver().openInputStream(Uri.parse(record.targetUri))) {
            if (in != null) observed = ContentContracts.hashHex(in);
        } catch (Exception unavailable) {
            observed = null;
        }
        PendingWriteReconciler.Resolution result = PendingWriteReconciler.resolve(record.toPending(), observed);
        SQLiteDatabase db = LibraryDatabase.get(context).getWritableDatabase();
        db.beginTransaction();
        try {
            if (!pending.isCurrent(record)) return null;
            switch (result.decision) {
                case COMMIT_VERSION:
                    if (record.replaceOriginal && record.bookId != null && !record.bookId.isEmpty()) {
                        revisions.register(record.bookId, record.targetUri, new ContentContracts.Revision(
                                record.targetUri, record.intendedSha, record.size, System.currentTimeMillis()), record.targetUri);
                    }
                    pending.acknowledge(record.id);
                    break;
                case NOT_WRITTEN:
                    pending.acknowledge(record.id);
                    break;
                case CONFLICT:
                case INVALID:
                    pending.updateState(record.id, PendingWriteStore.CONFLICT, result.detail);
                    break;
                case UNREADABLE:
                    pending.updateState(record.id, record.state, result.detail);
                    break;
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return result.decision;
    }
}
