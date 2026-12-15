/*
 * ============================================================================
 * Name        : HotspotPrereqs.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-641. The single rule for "which hotspot preconditions does this OS need, and
 *               which are unmet right now". Pure (no android.*), so it has JVM tests and the three
 *               share screens (Connect, Clone, Content Exchange Share) read one answer. Only the
 *               system toggles are modelled; the runtime permission keeps its native prompt
 *               (HotspotPermissions). See ADR-K2GO-641.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.domain;

import java.util.ArrayList;
import java.util.List;

public final class HotspotPrereqs {

    /** Build.VERSION_CODES.TIRAMISU. From this API, NEARBY_WIFI_DEVICES replaces Location services. */
    static final int API_TIRAMISU = 33;

    private HotspotPrereqs() {}

    /**
     * The toggles this OS needs, in the order to show them.
     *
     * @param sdkInt            the device API level.
     * @param wifiDirectHotspot the app will use the Wi-Fi Direct fixed-credential path (it needs
     *                          Wi-Fi on). False means the LocalOnlyHotspot path, whose Wi-Fi need is
     *                          OEM-dependent, so Wi-Fi is not forced there.
     */
    public static List<HotspotPrereq> requiredFor(int sdkInt, boolean wifiDirectHotspot) {
        List<HotspotPrereq> req = new ArrayList<>(2);
        if (wifiDirectHotspot) {
            req.add(HotspotPrereq.WIFI);
        }
        if (sdkInt < API_TIRAMISU) {
            req.add(HotspotPrereq.LOCATION);
        }
        return req;
    }

    /**
     * The unmet subset of {@link #requiredFor}, in the same order. An empty list means the hotspot
     * can start without the checklist: the common case (Wi-Fi on) shows no window.
     */
    public static List<HotspotPrereq> missing(int sdkInt, boolean wifiDirectHotspot,
                                              boolean wifiOn, boolean locationOn) {
        List<HotspotPrereq> miss = new ArrayList<>(2);
        for (HotspotPrereq p : requiredFor(sdkInt, wifiDirectHotspot)) {
            boolean met = (p == HotspotPrereq.WIFI) ? wifiOn : locationOn;
            if (!met) {
                miss.add(p);
            }
        }
        return miss;
    }
}
