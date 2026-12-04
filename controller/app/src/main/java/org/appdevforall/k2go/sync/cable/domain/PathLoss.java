/*
 * ============================================================================
 * Name        : PathLoss.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Why the receiving phone has no path to the sender left
 *               (K2GO-481), from what this phone knows itself. A pulled cable
 *               is a cause only when the cable was the only path: with Wi-Fi
 *               too, the copy continues on Wi-Fi. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.cable.domain;

public final class PathLoss {

    public enum Cause {
        /** The Wi-Fi of this phone is off and no cable is linked. */
        WIFI_OFF_HERE,
        /** Only the cable carried the copy, and the cable link is gone. */
        CABLE_LOST,
        /** This phone cannot tell why (the sender went silent, or the network dropped). */
        UNKNOWN
    }

    private PathLoss() {
    }

    /**
     * @param ownWifiOn   the Wi-Fi of this phone is on
     * @param wifiRan     a copy ran over Wi-Fi during this pull
     * @param cableRan    a copy ran over the cable during this pull
     * @param cableLinked the cable link is open now
     */
    public static Cause of(boolean ownWifiOn, boolean wifiRan, boolean cableRan, boolean cableLinked) {
        if (cableRan && !wifiRan && !cableLinked) return Cause.CABLE_LOST;
        if (!ownWifiOn && !cableLinked) return Cause.WIFI_OFF_HERE;
        return Cause.UNKNOWN;
    }
}
