import org.openleaf.reader.core.StatsExport;

import java.util.LinkedHashMap;
import java.util.Map;

public final class StatsExportTest {
    public static void main(String[] args) {
        Map<String, Long> days = new LinkedHashMap<>();
        days.put("2026-11-30", 0L);
        days.put("2026-12-01", 93L);
        equal("\uFEFF日期,时长（秒）\r\n2026-11-30,0\r\n2026-12-01,93\r\n",
                StatsExport.CSV.render(days));
        equal("# 阅读记录（近 12 周）\n\n| 日期 | 时长（秒） |\n| --- | ---: |\n| 2026-11-30 | 0 |\n| 2026-12-01 | 93 |\n",
                StatsExport.MARKDOWN.render(days));
        equal("\uFEFF日期,时长（秒）\r\n", StatsExport.CSV.render(Map.of()));
        equal(".csv", StatsExport.CSV.extension);
        equal(".md", StatsExport.MARKDOWN.extension);
        System.out.println("StatsExportTest: 5 checks passed");
    }

    private static void equal(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected: " + expected + " / Actual: " + actual);
    }
}
