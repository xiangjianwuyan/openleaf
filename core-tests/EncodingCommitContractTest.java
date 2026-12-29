import java.nio.file.Files;
import java.nio.file.Path;

/** Guards the Activity's wiring; decoding itself is exercised by the text-index tests. */
public class EncodingCommitContractTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of("app/src/main/java/org/openleaf/reader/ReaderActivity.java"));
        String chooser = between(source, "private void openEncodingSettings()", "private void reopenWithEncoding(");
        String request = between(source, "private void reopenWithEncoding(", "private boolean hasBookRuleOverride(");
        String change = between(source, "private void reopenTextIndex(", "private void finishIndexChange(");
        if (chooser.contains("prefs.edit()") || !chooser.contains("reopenWithEncoding(which)")) {
            throw new AssertionError("Selecting an encoding must not persist it before opening succeeds");
        }
        if (!request.contains("() -> prefs.edit().putInt(\"text_encoding_\" + id, which).apply()")) {
            throw new AssertionError("The successful reopen must persist the chosen encoding");
        }
        int accepted = change.indexOf("book = fresh;");
        int commit = change.indexOf("onSuccess.run();");
        int indexCheck = change.indexOf("TextIndexRegistry.current(this, id)");
        if (!(accepted >= 0 && accepted < commit && commit < indexCheck)) {
            throw new AssertionError("Compare the search index against the newly committed settings");
        }
    }

    private static String between(String source, String start, String end) {
        int left = source.indexOf(start);
        if (left < 0) throw new AssertionError(start);
        int right = source.indexOf(end, left + start.length());
        if (right < 0) throw new AssertionError(end);
        return source.substring(left, right);
    }
}
