package org.openleaf.reader;

import static org.junit.Assert.*;
import java.net.InetAddress;
import java.io.IOException;
import org.junit.Test;

public class VeneraHttpTest {
    @Test public void detectsLegacyCatalogButNotNormalJsonAdapter() {
        assertEquals("https://cdn.jsdelivr.net/gh/owner/venera-configs@main/index.json",
                VeneraHttp.catalogUrl("https://cdn.jsdelivr.net/gh/owner/venera-configs@main/index.json/"));
        assertNull(VeneraHttp.catalogUrl("https://example.com/api/index.json/"));
    }

    @Test public void rejectsNonPublicAndReservedDestinationAddresses() throws Exception {
        for (String value : new String[]{"127.0.0.1", "10.0.0.2", "100.100.2.2", "192.168.1.7",
                "169.254.169.254", "198.19.32.1", "203.0.113.4", "::1", "fc00::1", "2001:db8::1", "2002:7f00:1::1"})
            assertFalse(value, VeneraHttp.publicAddress(InetAddress.getByName(value)));
        for (String value : new String[]{"1.1.1.1", "2606:4700::1111"})
            assertTrue(value, VeneraHttp.publicAddress(InetAddress.getByName(value)));
    }

    @Test public void rejectsDirectLocalAndNonHttpsUrlsBeforeDial() throws Exception {
        for (String value : new String[]{"https://127.0.0.1/", "https://[::1]/", "http://example.com/",
                "https://user:pass@example.com/", "file:///etc/passwd"}) {
            try { VeneraHttp.checked(value); fail(value); }
            catch (IOException expected) { /* No network request was started. */ }
        }
    }
}
