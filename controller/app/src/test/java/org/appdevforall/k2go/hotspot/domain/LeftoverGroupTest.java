package org.appdevforall.k2go.hotspot.domain;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** K2GO-545: which Wi-Fi Direct group the app may remove at its start. */
public class LeftoverGroupTest {

    private static final String LAST = "DIRECT-K2GO-774";

    @Test
    public void theGroupThatTheAppStartedLastIsOurs() {
        assertTrue(LeftoverGroup.isOurs(true, LAST, LAST));
    }

    @Test
    public void aGroupOfAnotherAppOrBuildStays() {
        assertFalse(LeftoverGroup.isOurs(true, "DIRECT-xy-Printer", LAST));
        assertFalse(LeftoverGroup.isOurs(true, "DIRECT-K2GO-276", LAST));
    }

    @Test
    public void aGroupThatThisPhoneOnlyJoinedStays() {
        assertFalse(LeftoverGroup.isOurs(false, LAST, LAST));
    }

    @Test
    public void noNameIsNotOurs() {
        assertFalse(LeftoverGroup.isOurs(true, null, LAST));
    }
}
