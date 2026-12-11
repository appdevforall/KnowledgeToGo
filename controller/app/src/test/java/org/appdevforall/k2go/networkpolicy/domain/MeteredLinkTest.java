package org.appdevforall.k2go.networkpolicy.domain;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Pure-JVM tests for the link kind that names the metered notice (K2GO-590). */
public class MeteredLinkTest {

    @Test
    public void cellular_isMobileData() {
        assertEquals(MeteredLink.MOBILE_DATA, MeteredLink.from(true, false));
    }

    @Test
    public void wifi_isWifi() {
        assertEquals(MeteredLink.WIFI, MeteredLink.from(false, true));
    }

    @Test
    public void cellularAndWifi_isMobileData() {
        assertEquals(MeteredLink.MOBILE_DATA, MeteredLink.from(true, true));
    }

    @Test
    public void neither_isOther() {
        assertEquals(MeteredLink.OTHER, MeteredLink.from(false, false));
    }
}
