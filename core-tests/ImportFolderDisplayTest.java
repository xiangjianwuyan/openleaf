import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.openleaf.reader.core.ImportFolderDisplay;

public class ImportFolderDisplayTest {
    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static final class Item implements ImportFolderDisplay.SortItem {
        final String name;
        final String path;
        final long size;
        final boolean imported;

        Item(String name, String path, long size, boolean imported) {
            this.name = name;
            this.path = path;
            this.size = size;
            this.imported = imported;
        }

        public String name() { return name; }
        public String relativePath() { return path; }
        public long size() { return size; }
        public boolean alreadyImported() { return imported; }
    }

    public static void main(String[] args) {
        require("内部存储 / Download / Books".equals(
                ImportFolderDisplay.friendlyTreePath("primary:Download/Books", "x")), "primary sub");
        require("内部存储".equals(
                ImportFolderDisplay.friendlyTreePath("primary:", "x")), "primary root");
        require("外置存储 (B68D-37C9) / OLMix51a55d".equals(
                ImportFolderDisplay.friendlyTreePath("B68D-37C9:OLMix51a55d", "x")), "external volume");
        require("主目录 / Docs".equals(
                ImportFolderDisplay.friendlyTreePath("home:Docs/", "x")), "home volume");
        require("备用目录".equals(
                ImportFolderDisplay.friendlyTreePath("", "备用目录")), "fallback");

        require("TXT/MD".equals(ImportFolderDisplay.formatBadgeLabel("txt")), "txt badge");
        require("EPUB".equals(ImportFolderDisplay.formatBadgeLabel("epub")), "epub badge");

        Item a = new Item("Alpha.epub", "Alpha.epub", 500, true);
        Item b = new Item("Beta.txt", "Beta.txt", 100, false);
        Item c = new Item("Gamma.pdf", "Gamma.pdf", 2000, false);

        List<Item> byNew = Arrays.asList(a, b, c);
        Collections.sort(byNew, ImportFolderDisplay.comparator(ImportFolderDisplay.SortOrder.NEW_FIRST));
        require("Beta.txt".equals(byNew.get(0).name), "new first beta");
        require("Gamma.pdf".equals(byNew.get(1).name), "new first gamma");
        require("Alpha.epub".equals(byNew.get(2).name), "imported last");

        List<Item> bySize = Arrays.asList(a, b, c);
        Collections.sort(bySize, ImportFolderDisplay.comparator(ImportFolderDisplay.SortOrder.SIZE_DESC));
        require("Gamma.pdf".equals(bySize.get(0).name) && "Alpha.epub".equals(bySize.get(1).name), "size desc");

        List<Item> byName = Arrays.asList(c, b, a);
        Collections.sort(byName, ImportFolderDisplay.comparator(ImportFolderDisplay.SortOrder.NAME_ASC));
        require("Alpha.epub".equals(byName.get(0).name) && "Gamma.pdf".equals(byName.get(2).name), "name asc");

        System.out.println("PASS ImportFolderDisplay friendly path & sorting");
    }
}
