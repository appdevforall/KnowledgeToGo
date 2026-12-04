package org.appdevforall.k2go.sync.cable.domain;

import static org.junit.Assert.assertEquals;

import org.appdevforall.k2go.sync.cable.domain.PathLoss.Cause;
import org.junit.Test;

public class PathLossTest {

    // of(ownWifiOn, wifiRan, cableRan, cableLinked)

    @Test
    public void ownWifiOffWithNoCableIsNamed() {
        assertEquals(Cause.WIFI_OFF_HERE, PathLoss.of(false, true, false, false));
        assertEquals(Cause.WIFI_OFF_HERE, PathLoss.of(false, false, false, false));
    }

    @Test
    public void pulledCableIsNamedOnlyWhenItWasTheOnlyPath() {
        assertEquals(Cause.CABLE_LOST, PathLoss.of(true, false, true, false));
        assertEquals(Cause.CABLE_LOST, PathLoss.of(false, false, true, false));
        // With Wi-Fi too, the cable is not the cause.
        assertEquals(Cause.UNKNOWN, PathLoss.of(true, true, true, false));
        assertEquals(Cause.WIFI_OFF_HERE, PathLoss.of(false, true, true, false));
    }

    @Test
    public void aLinkedCableOrAWorkingWifiIsNotKnownHere() {
        assertEquals(Cause.UNKNOWN, PathLoss.of(true, true, false, false));   // the sender went silent
        assertEquals(Cause.UNKNOWN, PathLoss.of(false, false, true, true));
        assertEquals(Cause.UNKNOWN, PathLoss.of(true, true, true, true));
    }
}
