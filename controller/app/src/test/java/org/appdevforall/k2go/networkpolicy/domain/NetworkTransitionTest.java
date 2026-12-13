package org.appdevforall.k2go.networkpolicy.domain;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Pure-JVM tests for the "warn on becoming metered" edge rule. */
public class NetworkTransitionTest {

    @Test
    public void unmeteredToMetered_warns() {
        assertTrue(NetworkTransition.shouldWarn(
                NetworkClass.UNMETERED, null, NetworkClass.METERED, MeteredLink.MOBILE_DATA));
    }

    @Test
    public void noneToMetered_warns() {
        assertTrue(NetworkTransition.shouldWarn(
                NetworkClass.NONE, null, NetworkClass.METERED, MeteredLink.WIFI));
    }

    @Test
    public void meteredToMetered_sameLink_doesNotWarn() {
        assertFalse(NetworkTransition.shouldWarn(
                NetworkClass.METERED, MeteredLink.MOBILE_DATA, NetworkClass.METERED, MeteredLink.MOBILE_DATA));
    }

    @Test
    public void meteredToMetered_otherLink_warns() {
        assertTrue(NetworkTransition.shouldWarn(
                NetworkClass.METERED, MeteredLink.MOBILE_DATA, NetworkClass.METERED, MeteredLink.WIFI));
    }

    @Test
    public void meteredToUnmetered_doesNotWarn() {
        assertFalse(NetworkTransition.shouldWarn(
                NetworkClass.METERED, MeteredLink.WIFI, NetworkClass.UNMETERED, null));
    }

    @Test
    public void meteredToNone_doesNotWarn() {
        assertFalse(NetworkTransition.shouldWarn(
                NetworkClass.METERED, MeteredLink.WIFI, NetworkClass.NONE, null));
    }
}
