/*
 * ============================================================================
 * Name        : StationWifi.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-615. The rule for "which IPv4 does this phone have as a client on a Wi-Fi
 *               network", from the networks that ConnectivityManager reports. Pure (no android.*),
 *               so the rule has JVM tests. The wlan0 name is not used: some phones run the
 *               LocalOnlyHotspot on wlan0 (LG K8, Android 8.1).
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.domain;

import java.util.List;

public final class StationWifi {

    private StationWifi() {}

    /** One network flattened to the facts the rule needs. */
    public static final class Net {
        public final boolean wifi;
        public final boolean vpn;
        public final boolean internet;
        public final String ipv4;   // the first IPv4 of the link; null when it has none yet

        public Net(boolean wifi, boolean vpn, boolean internet, String ipv4) {
            this.wifi = wifi;
            this.vpn = vpn;
            this.internet = internet;
            this.ipv4 = ipv4;
        }
    }

    /** The answer. [onWifi] with a null [ipv4]: a Wi-Fi network is up but has no IPv4 yet. */
    public static final class Result {
        public final boolean onWifi;
        public final String ipv4;

        Result(boolean onWifi, String ipv4) {
            this.onWifi = onWifi;
            this.ipv4 = ipv4;
        }
    }

    /**
     * A VPN is never the station network, also when it reports the Wi-Fi transport it runs over. With
     * more than one Wi-Fi network, the one with internet wins: a second one is usually a local-only
     * link (Android 12+). Else the first Wi-Fi network with an IPv4, so an offline school Wi-Fi works.
     */
    public static Result pick(List<Net> nets) {
        boolean onWifi = false;
        String first = null;
        if (nets != null) {
            for (Net n : nets) {
                if (n == null || !n.wifi || n.vpn) continue;
                onWifi = true;
                if (n.ipv4 == null) continue;
                if (n.internet) return new Result(true, n.ipv4);
                if (first == null) first = n.ipv4;
            }
        }
        return new Result(onWifi, first);
    }
}
