package org.nuviotrlns.phone;

import static org.junit.Assert.*;
import java.net.InetAddress;
import java.net.URI;
import org.junit.Test;

public final class ProviderHttpTest {
    @Test public void refusesPrivateAddressesAndFamilyEndpoints() throws Exception {
        for (String ip : new String[]{"0.0.0.0", "127.0.0.1", "169.254.169.254", "10.0.0.1", "100.64.1.1",
                "192.168.1.1", "192.0.2.1", "::1", "fc00::1", "64:ff9b::a00:1", "2001:db8::1"}) {
            assertFalse(ip, ProviderHttp.publicAddress(InetAddress.getByName(ip)));
        }
        assertTrue(ProviderHttp.publicAddress(InetAddress.getByName("1.1.1.1")));
        assertTrue(ProviderHttp.publicAddress(InetAddress.getByName("2606:4700:4700::1111")));
        URI family = URI.create("https://fixture.family.workers.dev");
        assertThrows(IllegalArgumentException.class, () -> ProviderHttp.allowed(family, family + "/video"));
        assertThrows(IllegalArgumentException.class, () -> ProviderHttp.allowed(family, "https://fixture.supabase.co/auth/v1"));
        assertThrows(IllegalArgumentException.class, () -> ProviderHttp.allowed(family, "https://provider.example.org/p/private"));
        assertEquals("provider.example.org", ProviderHttp.allowed(family, "https://provider.example.org/video").getHost());
    }
}
