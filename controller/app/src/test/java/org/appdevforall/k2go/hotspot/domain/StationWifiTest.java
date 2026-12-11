package org.appdevforall.k2go.hotspot.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.appdevforall.k2go.hotspot.domain.StationWifi.Net;
import org.appdevforall.k2go.hotspot.domain.StationWifi.Result;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** K2GO-615: the station Wi-Fi address comes from the networks, not from the wlan0 name. */
public class StationWifiTest {

    @Test
    public void no_wifi_network_is_not_on_wifi() {
        Result r = StationWifi.pick(Collections.singletonList(new Net(false, false, true, "10.45.1.2")));
        assertFalse(r.onWifi);
        assertNull(r.ipv4);
    }

    @Test
    public void null_list_is_not_on_wifi() {
        assertFalse(StationWifi.pick(null).onWifi);
    }

    @Test
    public void wifi_network_gives_its_address() {
        Result r = StationWifi.pick(Collections.singletonList(new Net(true, false, true, "192.168.1.126")));
        assertTrue(r.onWifi);
        assertEquals("192.168.1.126", r.ipv4);
    }

    @Test
    public void vpn_over_wifi_is_skipped() {
        Result r = StationWifi.pick(Arrays.asList(
                new Net(true, true, true, "10.8.0.2"),
                new Net(true, false, true, "192.168.1.126")));
        assertEquals("192.168.1.126", r.ipv4);
    }

    @Test
    public void wifi_with_no_ipv4_yet_is_on_wifi_with_no_address() {
        // The caller then uses the wlan0 name rule, so the wlan0 address is never served as the hotspot.
        Result r = StationWifi.pick(Collections.singletonList(new Net(true, false, false, null)));
        assertTrue(r.onWifi);
        assertNull(r.ipv4);
    }

    @Test
    public void wifi_with_internet_wins_over_a_local_only_wifi() {
        Result r = StationWifi.pick(Arrays.asList(
                new Net(true, false, false, "192.168.49.20"),
                new Net(true, false, true, "192.168.1.126")));
        assertEquals("192.168.1.126", r.ipv4);
    }

    @Test
    public void offline_wifi_alone_still_counts() {
        Result r = StationWifi.pick(Arrays.asList(
                new Net(false, false, true, "10.45.1.2"),
                new Net(true, false, false, "192.168.0.15")));
        assertEquals("192.168.0.15", r.ipv4);
    }
}
