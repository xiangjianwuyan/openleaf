import org.openleaf.reader.core.PendingWriteReconciler;

/** Regression checks: lack of an observed digest never proves a write did not happen. */
public final class PendingWriteReconcilerTest {
    private static final String OLD = "a".repeat(64);
    private static final String NEW = "b".repeat(64);
    private static final String THIRD = "c".repeat(64);
    private static int checks;

    public static void main(String[] args) {
        PendingWriteReconciler.PendingWrite pending = pending(OLD, NEW);
        for (String observed : new String[]{null, "", " ", "invalid", "a".repeat(63), "a".repeat(65), "g".repeat(64), "\n" + NEW}) {
            PendingWriteReconciler.Resolution unreadable = PendingWriteReconciler.resolve(pending, observed);
            same("UNREADABLE", unreadable.decision.name(), "unavailable or malformed observation must retain ledger");
            require(unreadable.needsUserAction(), "unreadable target requests reauthorization or retry");
            same("COMMIT_VERSION", PendingWriteReconciler.resolve(pending, NEW).decision.name(), "retry after access restored commits intended version");
            same("NOT_WRITTEN", PendingWriteReconciler.resolve(pending, OLD).decision.name(), "retry can confirm old content unchanged");
        }
        same("COMMIT_VERSION", PendingWriteReconciler.resolve(pending, NEW.toUpperCase()).decision.name(), "uppercase intended fingerprint");
        same("NOT_WRITTEN", PendingWriteReconciler.resolve(pending, OLD.toUpperCase()).decision.name(), "uppercase old fingerprint");
        same("CONFLICT", PendingWriteReconciler.resolve(pending, THIRD).decision.name(), "third valid content is a conflict");
        require(PendingWriteReconciler.resolve(pending, THIRD).needsUserAction(), "conflict needs user choice");
        same("CONFLICT", PendingWriteReconciler.resolve(pending(null, NEW), OLD).decision.name(), "unknown old hash cannot prove not-written");
        same("CONFLICT", PendingWriteReconciler.resolve(pending("", NEW), OLD).decision.name(), "empty old hash cannot prove not-written");
        same("COMMIT_VERSION", PendingWriteReconciler.resolve(pending(NEW, NEW), NEW).decision.name(), "unchanged intended bytes still commit version");
        same("INVALID", PendingWriteReconciler.resolve(pending(OLD, "bad"), null).decision.name(), "invalid intended record remains invalid");
        same("INVALID", PendingWriteReconciler.resolve(pending("bad", NEW), null).decision.name(), "invalid old record remains invalid");
        same("NOTHING", PendingWriteReconciler.resolve(null, null).decision.name(), "no ledger no action");
        require(!PendingWriteReconciler.resolve(pending, OLD).needsUserAction(), "known old content is definitive");
        require(!PendingWriteReconciler.resolve(pending, NEW).needsUserAction(), "known intended content is definitive");
        System.out.println("PASS: " + checks + " pending write reconciliation checks");
    }

    private static PendingWriteReconciler.PendingWrite pending(String oldSha, String newSha) {
        return new PendingWriteReconciler.PendingWrite("content://fixture/book", oldSha, newSha, 12, "fixture-book");
    }
    private static void same(String expected, String actual, String label) {
        require(expected.equals(actual), label + ": expected " + expected + " but was " + actual);
    }
    private static void require(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
