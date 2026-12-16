import org.openleaf.reader.core.ComicFlow;
import java.util.Arrays;
import java.util.List;

public final class ComicArchiveCoverTest {
    public static void main(String[] args) throws Exception {
        List<String> venera = Arrays.asList("10.png", "cover.PNG", "2.webp", "metadata.json",
                "ComicInfo.xml", "../cover.jpg");
        ComicFlow.ComicMeta indexed = ComicFlow.metaFrom(venera);
        same(2, indexed.pageCount);
        same("cover.PNG", indexed.coverEntry);
        same(Arrays.asList("2.webp", "10.png"), ComicFlow.imagePages(venera));
        ComicFlow.ComicMeta normal = ComicFlow.metaFrom(Arrays.asList("10.png", "2.png", "cover.jpg"));
        same(3, normal.pageCount);
        same("2.png", normal.coverEntry);
        same("cover.jpg", ComicFlow.metaFrom(Arrays.asList("cover.jpg", "ComicInfo.xml")).coverEntry);
        System.out.println("PASS: 6 comic archive cover checks");
    }

    private static void same(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected=" + expected + " actual=" + actual);
    }
}
