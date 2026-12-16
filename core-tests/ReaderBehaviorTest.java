import org.openleaf.reader.core.ReaderBehavior;
import org.openleaf.reader.core.ReaderBehavior.Option;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class ReaderBehaviorTest {
    public static void main(String[] args) {
        Map<String, Boolean> preferences = new HashMap<>();
        Set<String> keys = new HashSet<>();
        for (Option option : Option.values()) {
            assertThat(keys.add(option.key), "Duplicate preference key: " + option.key);
            assertThat(!ReaderBehavior.enabled(option, preferences::getOrDefault), "Must start off: " + option);
            preferences.put(option.key, true);
            for (Option other : Option.values()) {
                assertThat(ReaderBehavior.enabled(other, preferences::getOrDefault) == (other == option),
                        "Toggles must be independent: " + option + " / " + other);
            }
            preferences.put(option.key, false);
            assertThat(!ReaderBehavior.enabled(option, preferences::getOrDefault), "Must turn off: " + option);
        }
        assertThat(keys.size() == 10, "Expected ten reader behavior switches");
        System.out.println("ReaderBehaviorTest: ten opt-in independent options passed");
    }

    private static void assertThat(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
