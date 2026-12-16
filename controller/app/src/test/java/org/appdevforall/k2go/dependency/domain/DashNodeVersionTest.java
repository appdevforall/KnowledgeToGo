package org.appdevforall.k2go.dependency.domain;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** K2GO-658: the one version compare. DashboardVersion.atLeast delegates here. */
public class DashNodeVersionTest {
    private static final int[] MIN = {1, 6, 9};

    @Test public void comparesEachPart() {
        assertTrue(DashNodeVersion.atLeast("1.6.9", MIN));
        assertTrue(DashNodeVersion.atLeast("1.6.10", MIN));
        assertTrue(DashNodeVersion.atLeast("1.7.0", MIN));
        assertTrue(DashNodeVersion.atLeast("2.0.0", MIN));
        assertFalse(DashNodeVersion.atLeast("1.6.8", MIN));
        assertFalse(DashNodeVersion.atLeast("1.5.99", MIN));
    }

    @Test public void ignoresSuffixAndShortVersions() {
        assertTrue(DashNodeVersion.atLeast("1.6.9-beta", MIN));
        assertTrue(DashNodeVersion.atLeast("1.6.9+build5", MIN));
        assertFalse(DashNodeVersion.atLeast("1.6", MIN));
        assertTrue(DashNodeVersion.atLeast("1.7", MIN));
    }

    @Test public void nullOrJunkIsBelow() {
        assertFalse(DashNodeVersion.atLeast(null, MIN));
        assertFalse(DashNodeVersion.atLeast("", MIN));
        assertFalse(DashNodeVersion.atLeast("not-a-version", MIN));
    }

    @Test public void readable() {
        assertTrue(DashNodeVersion.isReadable("1.6.9"));
        assertTrue(DashNodeVersion.isReadable("1.6.9-rc1"));
        assertFalse(DashNodeVersion.isReadable(null));
        assertFalse(DashNodeVersion.isReadable(""));
        assertFalse(DashNodeVersion.isReadable("not-a-version"));
    }
}
