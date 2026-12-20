import org.openleaf.reader.core.TypographyCss;
import org.openleaf.reader.core.TypographyIntent;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/** Vertical reading preference migrates safely and adds only a CSS writing-mode switch. */
public final class TypographyVerticalModeTest {
    private static int passed, failed;

    private static final class Store implements TypographyIntent.IntStore {
        final Map<String, Integer> values = new HashMap<String, Integer>();
        public int get(String key, int fallback) {
            Integer value = values.get(key);
            return value == null ? fallback : value;
        }
        public void put(String key, int value) { values.put(key, value); }
        public void flush() { }
    }

    private static void check(boolean condition, String label) {
        if (condition) { passed++; System.out.println("PASS " + label); }
        else { failed++; System.out.println("FAIL " + label); }
    }

    public static void main(String[] args) {
        schemaOneMigratesWithoutChangingExistingTypography();
        verticalWritingOverridesBookDirectionButCanBeDisabled();
        System.out.println("TypographyVerticalModeTest PASS " + passed + " FAIL " + failed);
        if (failed != 0) System.exit(1);
    }

    private static void schemaOneMigratesWithoutChangingExistingTypography() {
        Store store = new Store();
        store.put(TypographyIntent.KEY_SCHEMA, 1);
        store.put("typo_font", 28);
        store.put("typo_line", 5);
        store.put("typo_align", TypographyIntent.ALIGN_CENTER);
        TypographyIntent intent = TypographyIntent.load(store);
        check(store.get(TypographyIntent.KEY_SCHEMA, -1) == 2, "schema 1 upgrades to schema 2");
        check(intent.fontSize() == 28 && intent.lineIndex() == 5
                && intent.align() == TypographyIntent.ALIGN_CENTER,
                "schema migration retains existing typography values");
        try {
            Method getter = TypographyIntent.class.getMethod("vertical");
            check(Boolean.FALSE.equals(getter.invoke(intent)), "vertical mode defaults off for old preferences");
        } catch (ReflectiveOperationException missingVerticalSetting) {
            check(false, "vertical preference API is available: " + missingVerticalSetting);
        }
    }

    private static void verticalWritingOverridesBookDirectionButCanBeDisabled() {
        TypographyIntent intent = new TypographyIntent();
        try {
            Method setter = TypographyIntent.class.getMethod("setVertical", boolean.class);
            setter.invoke(intent, true);
            String vertical = TypographyCss.build(intent, true);
            check(vertical.contains("writing-mode:vertical-rl")
                    && vertical.contains("text-orientation:mixed"),
                    "vertical writing remains available when the book's layout is preferred");
            setter.invoke(intent, false);
            check(!TypographyCss.build(intent, false).contains("writing-mode"),
                    "horizontal mode does not inject writing-mode CSS");
        } catch (ReflectiveOperationException missingVerticalSetting) {
            check(false, "vertical preference API is available: " + missingVerticalSetting);
        }
    }
}
