package org.appdevforall.k2go.networkpolicy.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HostScopeTest {

    @Test
    public void localHostsStayLocal() {
        for (String h : new String[] {null, "", "localhost", "LOCALHOST", "box", "box.localhost", "k2go.local",
                "127.0.0.1", "10.0.0.5", "172.16.0.1", "172.31.255.255", "192.168.43.1", "169.254.1.1",
                "::1", "[::1]", "fe80::1", "fd12::3"}) {
            assertTrue(h, HostScope.isLocal(h));
        }
    }

    /** K2GO-581: every WebView proxy bypass rule covers only local hosts (one sample host each). */
    @Test
    public void proxyBypassRulesAreLocal() {
        String[][] samples = {
                {"localhost", "localhost"}, {"*.localhost", "box.localhost"}, {"*.local", "k2go.local"},
                {"127.0.0.0/8", "127.0.0.1"}, {"10.0.0.0/8", "10.255.0.1"}, {"172.16.0.0/12", "172.31.0.1"},
                {"192.168.0.0/16", "192.168.43.1"}, {"169.254.0.0/16", "169.254.9.9"},
                {"::1/128", "::1"}, {"fe80::/10", "febf::1"}, {"fc00::/7", "fdff::1"}};
        assertEquals(HostScope.PROXY_BYPASS_RULES.length, samples.length);
        for (int i = 0; i < samples.length; i++) {
            assertEquals(samples[i][0], HostScope.PROXY_BYPASS_RULES[i]);
            assertTrue(samples[i][1], HostScope.isLocal(samples[i][1]));
        }
        // Just outside each range: the internet, so the WebView must not bypass the proxy for it.
        for (String h : new String[] {"11.0.0.1", "172.15.255.1", "172.32.0.1", "192.169.0.1",
                "169.255.0.1", "fec0::1", "fe00::1"}) {
            assertFalse(h, HostScope.isLocal(h));
        }
    }

    @Test
    public void internetHostsAreNotLocal() {
        for (String h : new String[] {"k2go-download.appdevforall.org", "studio.learningequality.org",
                "tiles.example.com", "8.8.8.8", "172.32.0.1", "192.169.0.1", "1.2.3", "300.1.1.1",
                "2001:4860::8888", "localhost.evil.com"}) {
            assertFalse(h, HostScope.isLocal(h));
        }
    }
}
