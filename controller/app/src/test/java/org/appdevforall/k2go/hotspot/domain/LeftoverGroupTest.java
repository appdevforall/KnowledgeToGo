package org.appdevforall.k2go.hotspot.domain;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** K2GO-545: which Wi-Fi Direct group the app may remove at its start. */
public class LeftoverGroupTest {

    private static final String DEFAULT = "DIRECT-K2GO-774";
    private static final String CUSTOM = "DIRECT-K2GO-ROOM1";

    @Test
    public void aGroupWithAnOwnNameIsOurs() {
        assertTrue(LeftoverGroup.isOurs(true, DEFAULT, DEFAULT, CUSTOM));
        assertTrue(LeftoverGroup.isOurs(true, CUSTOM, DEFAULT, CUSTOM));
    }

    @Test
    public void aGroupOfAnotherAppOrBuildStays() {
        assertFalse(LeftoverGroup.isOurs(true, "DIRECT-xy-Printer", DEFAULT, CUSTOM));
        assertFalse(LeftoverGroup.isOurs(true, "DIRECT-K2GO-276", DEFAULT, CUSTOM));
    }

    @Test
    public void aGroupThatThisPhoneOnlyJoinedStays() {
        assertFalse(LeftoverGroup.isOurs(false, DEFAULT, DEFAULT, CUSTOM));
    }

    @Test
    public void noNameIsNotOurs() {
        assertFalse(LeftoverGroup.isOurs(true, null, DEFAULT, null));
    }
}
