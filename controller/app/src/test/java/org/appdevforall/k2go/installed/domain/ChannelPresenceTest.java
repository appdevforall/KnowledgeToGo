/*
 * ============================================================================
 * Name        : ChannelPresenceTest.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-679. Unit tests of ChannelPresence.
 * ============================================================================
 */
package org.appdevforall.k2go.installed.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.appdevforall.k2go.kolibri.domain.InstalledChannel;
import org.appdevforall.k2go.kolibri.domain.InstalledLibrary;
import org.junit.Test;

import java.util.Arrays;

public class ChannelPresenceTest {

    private static final String FULL = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String PART = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String META = "cccccccccccccccccccccccccccccccc";
    private static final String NONE = "dddddddddddddddddddddddddddddddd";

    private static InstalledLibrary library() {
        return InstalledLibrary.of(Arrays.asList(
                InstalledChannel.of(FULL, "Full", 3, 10, 10, 1000L, 1000L),
                InstalledChannel.of(PART, "Part", 1, 10, 4, 1000L, 400L),
                InstalledChannel.of(META, "Meta", 1, 10, 0, 1000L, 0L)));
    }

    @Test
    public void eachStateFromTheLibrary() {
        InstalledLibrary lib = library();
        assertEquals(ChannelPresence.ON_DEVICE, ChannelPresence.of(FULL, lib));
        assertEquals(ChannelPresence.PARTLY, ChannelPresence.of(PART, lib));
        assertEquals(ChannelPresence.ABSENT, ChannelPresence.of(META, lib));
        assertEquals(ChannelPresence.ABSENT, ChannelPresence.of(NONE, lib));
    }

    @Test
    public void noAnswerFromTheBoxIsNotKnownNeverAbsent() {
        assertEquals(ChannelPresence.UNKNOWN, ChannelPresence.of(FULL, InstalledLibrary.unknown()));
        assertEquals(ChannelPresence.UNKNOWN, ChannelPresence.of(FULL, null));
    }

    @Test
    public void aNewSystemHasNothing() {
        assertEquals(ChannelPresence.ABSENT, ChannelPresence.of(FULL, InstalledLibrary.empty()));
    }

    @Test
    public void onlyAWholeChannelOnTheDeviceCannotBePicked() {
        assertFalse(ChannelPresence.ON_DEVICE.canPick());
        assertTrue(ChannelPresence.PARTLY.canPick());
        assertTrue(ChannelPresence.ABSENT.canPick());
        assertTrue(ChannelPresence.UNKNOWN.canPick());
    }
}
