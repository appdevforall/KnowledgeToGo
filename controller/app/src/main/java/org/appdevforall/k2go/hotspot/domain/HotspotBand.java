/*
 * ============================================================================
 * Name        : HotspotBand.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-127. The hotspot's Wi-Fi band choice. One source for the band set, their
 *               stable persisted ids, and their order. The presentation layer maps each to a label
 *               and the Wi-Fi Direct layer maps each to WifiP2pConfig.GROUP_OWNER_BAND_*; neither
 *               re-lists the choices. Pure JVM (no Android). Automatic is the default (K2GO-561):
 *               the group follows the channel of the connected Wi-Fi, so the radio does not
 *               split time between two channels (a fixed 2.4 GHz gave ~3 MB/s next to 5 GHz Wi-Fi).
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.domain;

public enum HotspotBand {
    TWO_GHZ(0),
    FIVE_GHZ(1),
    AUTO(2);

    /** Stable id persisted in storage. Do not renumber existing values. */
    public final int id;

    HotspotBand(int id) { this.id = id; }

    public static final HotspotBand DEFAULT = AUTO;

    /**
     * True when a phone that has only 2.4 GHz cannot see a hotspot on [frequencyMhz]. False for 2.4 GHz
     * and for 0 (the frequency is not known): the screens then give no advice (K2GO-686).
     */
    public static boolean hiddenFromOnly24(int frequencyMhz) { return frequencyMhz >= 3000; }

    /** The band for a stored id, or {@link #DEFAULT} for an unknown/corrupt id. */
    public static HotspotBand fromId(int id) {
        for (HotspotBand b : values()) {
            if (b.id == id) return b;
        }
        return DEFAULT;
    }
}
