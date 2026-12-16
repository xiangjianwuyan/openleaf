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
        require(screen.contains("Intent.ACTION_OPEN_DOCUMENT)") && screen.contains("Intent.EXTRA_ALLOW_MULTIPLE")
                && screen.contains("if (result == RESULT_OK && data != null) {") && screen.contains("setResult(RESULT_OK, data);"),
                "Browse must use the SAF multi-picker and return successful results only");
        require(shelf.contains("request != REQUEST_LOCAL_IMPORT") && shelf.contains("PickerImport.active = new PickerImport(this, uris);"),
                "Document selection must continue through the existing book importer");
        require(!manifest.contains("MANAGE_EXTERNAL_STORAGE") && !manifest.contains("READ_EXTERNAL_STORAGE")
                && !manifest.contains("WRITE_EXTERNAL_STORAGE"), "Import must not request broad storage grants");
        System.out.println("PASS: 6 local book import wiring checks");
    }
}
