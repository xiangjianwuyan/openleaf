import java.nio.file.Files;
import java.nio.file.Path;

/** Source-level wiring regression; runnable without an Android device. */
public final class LocalBookImportContractTest {
    private static String source(String name) throws Exception {
        return Files.readString(Path.of("app/src/main/java/org/openleaf/reader", name + ".java"));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        String shelf = source("MainActivity");
        String screen = source("FolderImportActivity");
        String manifest = Files.readString(Path.of("app/src/main/AndroidManifest.xml"));
        require(shelf.contains("this::openLocalBookImport")
                && shelf.contains("startActivityForResult(new Intent(this, FolderImportActivity.class), REQUEST_LOCAL_IMPORT)"),
                "Shelf must open the unified import screen for a result");
        require(screen.contains("导入本机书籍") && screen.contains("智能导入书籍")
                && screen.contains("浏览本机书籍") && screen.contains("立即扫描"), "Unified screen labels are missing");
        require(screen.contains("if (tree != null && hasPermission(tree)) beginScan(tree);")
                && screen.contains("else chooseTree();") && screen.contains("Intent.ACTION_OPEN_DOCUMENT_TREE"),
                "Smart scan must reuse an authorized tree or request one through SAF");
        // 在持有临时授权的页面完成读取；书架只能接收回执，不能重新打开选择器返回的文档。
        require(screen.contains("Intent.ACTION_OPEN_DOCUMENT)") && screen.contains("Intent.EXTRA_ALLOW_MULTIPLE")
                && screen.contains("new PickerImport(this, selected, mode)")
                && screen.contains("PickerImport.Mode.BOOKS") && screen.contains("PickerImport.Mode.IMAGE_FOLDERS")
                && screen.contains("PickerImport.Mode.EPUB_COMIC")
                && screen.contains("setResult(RESULT_OK, task.receipt())")
                && !screen.contains("setResult(RESULT_OK, data);"),
                "Browse must not forward the original SAF result with its grant flags");
        String rn = Files.readString(Path.of("app/src/main/java/org/openleaf/reader/RnShellActivity.kt"));
        require(shelf.contains("request != REQUEST_LOCAL_IMPORT") && shelf.contains("PickerImport.summary(")
                && rn.contains("PickerImport.summary(") && !shelf.contains("PickerImport.selectedUris(")
                && !rn.contains("PickerImport.selectedUris("), "Both shelves must consume the receipt only once");
        require(shelf.contains("KEY_LOCAL_IMPORT_RESULT")
                && shelf.contains("state == null ? null : state.getBundle(KEY_LOCAL_IMPORT_RESULT)")
                && shelf.contains("out.putBundle(KEY_LOCAL_IMPORT_RESULT, pendingLocalImportResult)")
                && shelf.contains("showLocalImportResult(data)")
                && shelf.contains("pendingLocalImportResult = null"),
                "Native shelf must retain and clear the import receipt across recreation");
        require(!manifest.contains("MANAGE_EXTERNAL_STORAGE") && !manifest.contains("READ_EXTERNAL_STORAGE")
                && !manifest.contains("WRITE_EXTERNAL_STORAGE"), "Import must not request broad storage grants");
        System.out.println("PASS: 7 local book import wiring checks");
    }
}
