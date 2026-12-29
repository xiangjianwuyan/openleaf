import org.openleaf.reader.core.BookParser;
import org.openleaf.reader.core.EpubChapterIndexer;
import org.openleaf.reader.core.TextChapterIndexer;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;

/** Optional private-sample lane. Book files are supplied locally and never shipped with source. */
public final class ReportedBookSamplesCheck {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("usage: ReportedBookSamplesCheck <sample-directory>");
        File directory = new File(args[0]);
        File[] files = directory.listFiles(f -> f.isFile() && f.getName().matches("case-[0-9]{2}\\.(txt|epub)"));
        if (files == null || files.length == 0) throw new IllegalArgumentException("no numbered sample books");
        Arrays.sort(files);
        File cache = Files.createTempDirectory("openleaf-private-samples-").toFile();
        int accepted = 0, rejected = 0;
        try {
            for (File file : files) {
                long start = System.nanoTime();
                String kind = file.getName().endsWith(".epub") ? "epub" : "txt";
                String stage = "validate";
                File indexedCache = null;
                try {
                    BookParser.validateForImport(file, kind, null);
                    stage = "index";
                    int chapters;
                    long chars = 0;
                    long expectedOffset = 0;
                    if ("txt".equals(kind)) {
                        TextChapterIndexer.Result indexed = TextChapterIndexer.index(file, cache);
                        indexedCache = indexed.cacheFile;
                        chapters = indexed.chapters.size();
                        int priorSource = -1;
                        for (TextChapterIndexer.ChapterMeta chapter : indexed.chapters) {
                            if (chapter.charCount <= 0 || chapter.charCount > BookParser.MAX_CHAPTER_CHARS)
                                throw new AssertionError("unbounded TXT chapter " + chapter.charCount);
                            if (chapter.sourceStart <= priorSource) throw new AssertionError("non-monotonic source offset");
                            if (chapter.offset != expectedOffset) throw new AssertionError("TXT cache gap");
                            priorSource = chapter.sourceStart;
                            expectedOffset += chapter.byteSize;
                            chars += chapter.charCount;
                        }
                    } else {
                        EpubChapterIndexer.Result indexed = EpubChapterIndexer.index(file, cache);
                        indexedCache = indexed.cacheFile;
                        chapters = indexed.chapters.size();
                        for (EpubChapterIndexer.ChapterMeta chapter : indexed.chapters) {
                            if (chapter.charCount <= 0 || chapter.charCount > BookParser.MAX_CHAPTER_CHARS)
                                throw new AssertionError("unbounded EPUB chapter " + chapter.charCount);
                            if (chapter.offset != expectedOffset) throw new AssertionError("EPUB cache gap");
                            expectedOffset += chapter.cacheBytes;
                            chars += chapter.charCount;
                        }
                    }
                    if (chapters == 0 || indexedCache.length() != expectedOffset) throw new AssertionError("invalid cache");
                    accepted++;
                    System.out.println(file.getName() + "\tACCEPTED\tchapters=" + chapters + "\tchars=" + chars
                            + "\tms=" + ((System.nanoTime() - start) / 1_000_000));
                } catch (AssertionError assertion) {
                    throw new AssertionError(file.getName() + " " + stage + ": " + assertion.getMessage(), assertion);
                } catch (Exception failure) {
                    rejected++;
                    String reason = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
                    System.out.println(file.getName() + "\tREJECTED\tstage=" + stage + "\t" + reason.replace('\n', ' '));
                } finally {
                    if (indexedCache != null && !indexedCache.delete()) throw new IllegalStateException("cannot remove own sample cache");
                }
            }
        } finally {
            File[] leftovers = cache.listFiles();
            if (leftovers != null) for (File own : leftovers) Files.deleteIfExists(own.toPath());
            Files.deleteIfExists(cache.toPath());
        }
        System.out.println("SAMPLES accepted=" + accepted + " rejected=" + rejected + " total=" + files.length);
    }
}
