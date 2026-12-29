import org.openleaf.reader.core.FeatureCapabilities;

public class FeatureCapabilitiesTest {
    public static void main(String[] args) {
        int total = FeatureCapabilities.all().size();
        if (total != 8) throw new AssertionError("expected 8 capability slots, got " + total);
        if (FeatureCapabilities.countByStatus(FeatureCapabilities.Status.READY) < 4)
            throw new AssertionError("expected at least 4 READY local-first slots");
        if (FeatureCapabilities.countByStatus(FeatureCapabilities.Status.RESERVED) < 2)
            throw new AssertionError("expected at least 2 RESERVED future slots");
        String text = FeatureCapabilities.summary();
        if (!text.contains("GGUF") || !text.contains("WebDAV"))
            throw new AssertionError("summary must document reserved future upgrade slots");
        System.out.println("FeatureCapabilitiesTest PASS (" + total + " slots)");
    }
}
