import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.openleaf.reader.core.BookParser;

/** Same generated book and first-fragment workload for legacy and reading entry points. */
public final class EpubOpenBenchmark {
    public static void main(String[] args) throws Exception {
        if (args[0].equals("generate")) { generate(Path.of(args[1]), Integer.parseInt(args[2]), Boolean.parseBoolean(args[3])); return; }
        boolean fast = args[0].equals("reading");
        var opener = BookParser.class.getMethod(fast ? "openIllustratedForReading" : "openIllustrated", File.class);
        File file = new File(args[1]);
        for (int round = 0; round < 7; round++) {
            long start = System.nanoTime();
            try (BookParser.IllustratedBook book = (BookParser.IllustratedBook) opener.invoke(null, file)) {
                String first = book.html(0);
                if (!first.contains("Performance fixture")) throw new AssertionError("first body missing");
                long ready = System.nanoTime();
                System.out.printf(Locale.ROOT, "%s,%d,%.3f,%d,%d%n", args[0], round, (ready-start)/1e6, book.size(), first.length());
            }
        }
    }
    private static void generate(Path path, int chapters, boolean toc) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
            add(zip,"META-INF/container.xml","<container><rootfiles><rootfile full-path='OPS/book.opf'/></rootfiles></container>");
            StringBuilder manifest = new StringBuilder(), spine = new StringBuilder(), nav = new StringBuilder("<html><body><nav epub:type='toc' xmlns:epub='http://www.idpf.org/2007/ops'><ol>");
            for (int i=0;i<chapters;i++) {
                manifest.append("<item id='c").append(i).append("' href='c").append(i).append(".xhtml' media-type='application/xhtml+xml'/>");
                spine.append("<itemref idref='c").append(i).append("'/>");
                nav.append("<li><a href='c").append(i).append(".xhtml'>Title ").append(i).append("</a></li>");
                add(zip,"OPS/c"+i+".xhtml", "<html><head><title>Chapter "+i+"</title></head><body><h1>Performance fixture "+i+"</h1>"+"<p>中文正文 Mixed text，章节保持安全解析。Performance fixture.</p>".repeat(600)+"</body></html>");
            }
            if(toc) manifest.append("<item id='nav' href='nav.xhtml' media-type='application/xhtml+xml' properties='nav'/>");
            add(zip,"OPS/book.opf","<package><metadata><title>Benchmark</title></metadata><manifest>"+manifest+"</manifest><spine>"+spine+"</spine></package>");
            if(toc) add(zip,"OPS/nav.xhtml",nav+"</ol></nav></body></html>");
        }
    }
    private static void add(ZipOutputStream zip,String path,String text) throws Exception {
        zip.putNextEntry(new ZipEntry(path)); zip.write(text.getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
    }
}
