import org.openleaf.reader.core.BatchRenamePolicy;
import org.openleaf.reader.core.BatchRenamePolicy.Options;
import org.openleaf.reader.core.BatchRenamePolicy.Plan;
import org.openleaf.reader.core.BatchRenamePolicy.RenameItem;
import org.openleaf.reader.core.BatchRenamePolicy.SourceItem;
import org.openleaf.reader.core.BatchRenamePolicy.Status;
import org.openleaf.reader.core.StorageProvider;
import org.openleaf.reader.core.StorageProvider.Breadcrumb;
import org.openleaf.reader.core.StorageProvider.ConflictPolicy;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure JVM tests for BatchRenamePolicy and StorageProvider path/conflict/breadcrumb helpers.
 */
public final class BatchRenamePolicyTest {

    private static int passed = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
        passed++;
    }

    private static void checkEq(Object actual, Object expected, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("FAIL: " + msg + " expected=" + expected + " actual=" + actual);
        }
        passed++;
    }

    private static void checkThrows(Runnable fn, Class<? extends Throwable> expectedType, String msg) {
        try {
            fn.run();
        } catch (Throwable t) {
            if (expectedType.isInstance(t)) {
                passed++;
                return;
            }
            throw new AssertionError("FAIL: " + msg + " wrong exception: " + t, t);
        }
        throw new AssertionError("FAIL: " + msg + " expected " + expectedType.getSimpleName());
    }

    public static void main(String[] args) {
        testStorageProviderPathGuards();
        testConflictResolution();
        testBreadcrumbs();
        testLiteralReplaceAndPreserveExtension();
        testRegexCaptureAndSequenceTokens();
        testInvalidRegexAndInvalidTargetName();
        testDuplicateTargetsAndDirectoryCollision();
        System.out.println("BatchRenamePolicyTest PASS (" + passed + " checks)");
    }

    private static void testStorageProviderPathGuards() {
        checkEq(StorageProvider.requireSafeArchiveEntryPath("vol1/ch01/001.jpg"), "vol1/ch01/001.jpg", "normal path");
        checkEq(StorageProvider.requireSafeArchiveEntryPath("vol1\\ch01\\./001.jpg"), "vol1/ch01/001.jpg", "backslash and dot");
        checkThrows(() -> StorageProvider.requireSafeArchiveEntryPath("../secret.txt"), IllegalArgumentException.class, "leading parent traversal");
        checkThrows(() -> StorageProvider.requireSafeArchiveEntryPath("a/../../secret.txt"), IllegalArgumentException.class, "nested parent traversal");
        checkThrows(() -> StorageProvider.requireSafeArchiveEntryPath("/etc/passwd"), IllegalArgumentException.class, "absolute unix path");
        checkThrows(() -> StorageProvider.requireSafeArchiveEntryPath("C:/Windows/win.ini"), IllegalArgumentException.class, "windows drive letter");
        checkThrows(() -> StorageProvider.requireSafeArchiveEntryPath("a\0b.txt"), IllegalArgumentException.class, "nul byte");

        checkEq(StorageProvider.normalizeVirtualPath(null), "", "null normalizes to root");
        checkEq(StorageProvider.normalizeVirtualPath("/"), "", "slash normalizes to root");
        checkEq(StorageProvider.normalizeVirtualPath("/vol1/ch02/"), "vol1/ch02", "trim slashes");
        check(!StorageProvider.isValidFileName(".."), "dotdot invalid");
        check(!StorageProvider.isValidFileName("a/b.txt"), "slash invalid");
        check(StorageProvider.isValidFileName("第01卷.cbz"), "cjk valid");
        checkEq(StorageProvider.splitExtensionIndex(".gitignore"), -1, "dotfile has no extension");
        checkEq(StorageProvider.splitExtensionIndex("archive.tar.gz"), 11, "last dot is extension");
    }

    private static void testConflictResolution() {
        Set<String> existing = new HashSet<>(Arrays.asList("book.epub", "Book (1).epub", "notes"));
        checkEq(StorageProvider.resolveConflictName("fresh.txt", existing, ConflictPolicy.AUTO_RENAME), "fresh.txt", "no conflict");
        checkEq(StorageProvider.resolveConflictName("book.epub", existing, ConflictPolicy.SKIP), null, "skip returns null");
        checkEq(StorageProvider.resolveConflictName("book.epub", existing, ConflictPolicy.OVERWRITE), "book.epub", "overwrite returns same");
        checkEq(StorageProvider.resolveConflictName("BOOK.epub", existing, ConflictPolicy.AUTO_RENAME), "BOOK (2).epub", "auto rename skips existing (1) case-insensitively");
        checkEq(StorageProvider.resolveConflictName("notes", existing, ConflictPolicy.AUTO_RENAME), "notes (1)", "auto rename without extension");
    }

    private static void testBreadcrumbs() {
        List<Breadcrumb> root = StorageProvider.buildBreadcrumbs("已授权目录", "");
        checkEq(root.size(), 1, "root crumb count");
        checkEq(root.get(0).label, "已授权目录", "root label");
        checkEq(root.get(0).path, "", "root path");

        List<Breadcrumb> nested = StorageProvider.buildBreadcrumbs("demo.cbz", "vol1/ch02");
        checkEq(nested.size(), 3, "nested crumb count");
        checkEq(nested.get(1).label, "vol1", "crumb 1 label");
        checkEq(nested.get(1).path, "vol1", "crumb 1 path");
        checkEq(nested.get(2).label, "ch02", "crumb 2 label");
        checkEq(nested.get(2).path, "vol1/ch02", "crumb 2 path");
    }

    private static void testLiteralReplaceAndPreserveExtension() {
        List<SourceItem> items = Arrays.asList(
                new SourceItem("1", "RAW_01.txt", false),
                new SourceItem("2", "raw_02.txt", false));
        Set<String> dir = new HashSet<>(Arrays.asList("RAW_01.txt", "raw_02.txt", "other.txt"));

        Plan plan = BatchRenamePolicy.preview(
                items,
                dir,
                new Options("raw_", "chapter_", false, true, true, 1, 1));
        check(plan.canApply(), "literal replace plan canApply");
        checkEq(plan.readyCount, 2, "ready count");
        checkEq(plan.items.get(0).targetName, "chapter_01.txt", "item 0 target");
        checkEq(plan.items.get(1).targetName, "chapter_02.txt", "item 1 target");
    }

    private static void testRegexCaptureAndSequenceTokens() {
        List<SourceItem> items = Arrays.asList(
                new SourceItem("1", "ep_1_draft.mp3", false),
                new SourceItem("2", "ep_2_draft.mp3", false));
        Set<String> dir = new HashSet<>(Arrays.asList("ep_1_draft.mp3", "ep_2_draft.mp3"));

        Plan plan = BatchRenamePolicy.preview(
                items,
                dir,
                new Options("^ep_(\\d+)_draft$", "Track_{00n}_ep$1", true, false, true, 1, 1));
        check(plan.canApply(), "regex capture plan canApply");
        checkEq(plan.items.get(0).targetName, "Track_001_ep1.mp3", "regex item 0");
        checkEq(plan.items.get(1).targetName, "Track_002_ep2.mp3", "regex item 1");

        // Template-only mode (empty findPattern)
        Plan seqPlan = BatchRenamePolicy.preview(
                items,
                dir,
                new Options("", "{0n}-{name}", false, false, true, 10, 5));
        check(seqPlan.canApply(), "template-only plan canApply");
        checkEq(seqPlan.items.get(0).targetName, "10-ep_1_draft.mp3", "seq item 0");
        checkEq(seqPlan.items.get(1).targetName, "15-ep_2_draft.mp3", "seq item 1");
    }

    private static void testInvalidRegexAndInvalidTargetName() {
        List<SourceItem> items = Collections.singletonList(new SourceItem("1", "a.txt", false));
        Plan badRegex = BatchRenamePolicy.preview(
                items,
                Collections.singleton("a.txt"),
                new Options("[unclosed", "x", true, false, true, 1, 1));
        check(!badRegex.canApply(), "invalid regex cannot apply");
        check(badRegex.patternError != null && !badRegex.patternError.isEmpty(), "patternError populated");

        Plan badName = BatchRenamePolicy.preview(
                items,
                Collections.singleton("a.txt"),
                new Options("a", "bad/name", false, false, true, 1, 1));
        check(!badName.canApply(), "slash target cannot apply");
        checkEq(badName.invalidCount, 1, "invalid count");
        checkEq(badName.items.get(0).status, Status.INVALID_NAME, "status INVALID_NAME");
    }

    private static void testDuplicateTargetsAndDirectoryCollision() {
        List<SourceItem> dupItems = Arrays.asList(
                new SourceItem("1", "a.txt", false),
                new SourceItem("2", "b.txt", false));
        Plan dupPlan = BatchRenamePolicy.preview(
                dupItems,
                new HashSet<>(Arrays.asList("a.txt", "b.txt")),
                new Options("", "same", false, false, true, 1, 1));
        check(!dupPlan.canApply(), "duplicate target blocks apply");
        checkEq(dupPlan.duplicateCount, 2, "both items marked duplicate");

        List<SourceItem> colItems = Collections.singletonList(new SourceItem("1", "a.txt", false));
        Plan colPlan = BatchRenamePolicy.preview(
                colItems,
                new HashSet<>(Arrays.asList("a.txt", "Taken.txt")),
                new Options("a", "taken", false, false, true, 1, 1));
        check(!colPlan.canApply(), "collision with unselected file blocks apply");
        checkEq(colPlan.collisionCount, 1, "collision count");
        checkEq(colPlan.items.get(0).status, Status.COLLIDES_EXISTING, "status COLLIDES_EXISTING");
    }
}
