/*
 * ============================================================================
 * Name        : HotspotPrereqsTest.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-641. JVM truth table for the hotspot precondition rule (ADR-K2GO-641).
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

public class HotspotPrereqsTest {

    // requiredFor ------------------------------------------------------------

    @Test
    public void required_wifi_direct_on_api35_is_wifi_only() {
        // API 33+ uses NEARBY (a runtime prompt), so Location is not a toggle row.
        assertEquals(Collections.singletonList(HotspotPrereq.WIFI),
                HotspotPrereqs.requiredFor(35, true));
    }

    @Test
    public void required_localonly_on_api28_is_location_only() {
        // No Wi-Fi Direct path, so Wi-Fi is not forced (its LOH need is OEM-dependent).
        assertEquals(Collections.singletonList(HotspotPrereq.LOCATION),
                HotspotPrereqs.requiredFor(28, false));
    }

    @Test
    public void required_wifi_direct_on_api30_is_wifi_then_location_in_order() {
        assertEquals(Arrays.asList(HotspotPrereq.WIFI, HotspotPrereq.LOCATION),
                HotspotPrereqs.requiredFor(30, true));
    }

    @Test
    public void required_localonly_on_api35_is_empty() {
        // 33+ LocalOnlyHotspot: no toggle row; NEARBY is covered by its native prompt.
        assertTrue(HotspotPrereqs.requiredFor(35, false).isEmpty());
    }

    // missing ----------------------------------------------------------------

    @Test
    public void missing_oppo_api35_wifi_off_is_wifi() {
        // Measured case: Oppo CPH2557, Android 15, Wi-Fi off.
        assertEquals(Collections.singletonList(HotspotPrereq.WIFI),
                HotspotPrereqs.missing(35, true, false, false));
    }

    @Test
    public void missing_oppo_api35_wifi_on_is_empty() {
        // Wi-Fi on: no window, the hotspot just starts.
        assertTrue(HotspotPrereqs.missing(35, true, true, false).isEmpty());
    }

    @Test
    public void missing_huawei_api28_location_off_is_location() {
        // Measured case: Huawei JKM-LX3, Android 9, Wi-Fi on, FINE granted, Location off.
        assertEquals(Collections.singletonList(HotspotPrereq.LOCATION),
                HotspotPrereqs.missing(28, false, true, false));
    }

    @Test
    public void missing_huawei_api28_location_on_is_empty() {
        assertTrue(HotspotPrereqs.missing(28, false, true, true).isEmpty());
    }

    @Test
    public void missing_wifi_direct_api30_both_off_is_wifi_then_location() {
        List<HotspotPrereq> m = HotspotPrereqs.missing(30, true, false, false);
        assertEquals(Arrays.asList(HotspotPrereq.WIFI, HotspotPrereq.LOCATION), m);
    }

    @Test
    public void missing_wifi_direct_api30_wifi_on_location_off_is_location() {
        assertEquals(Collections.singletonList(HotspotPrereq.LOCATION),
                HotspotPrereqs.missing(30, true, true, false));
    }

    @Test
    public void missing_api33_boundary_has_no_location_row() {
        // The TIRAMISU boundary: at 33, Location stops being a toggle row.
        assertTrue(HotspotPrereqs.missing(33, false, true, false).isEmpty());
        assertEquals(Collections.singletonList(HotspotPrereq.WIFI),
                HotspotPrereqs.missing(33, true, false, false));
    }
}
