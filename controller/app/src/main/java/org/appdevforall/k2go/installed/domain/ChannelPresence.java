/*
 * ============================================================================
 * Name        : ChannelPresence.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-679. What Get more shows for one Kolibri channel.
 * ============================================================================
 */
package org.appdevforall.k2go.installed.domain;

import org.appdevforall.k2go.kolibri.domain.InstalledChannel;
import org.appdevforall.k2go.kolibri.domain.InstalledLibrary;

/**
 * K2GO-679: what Get more shows for one Kolibri channel of the catalog. The rule of "complete" and
 * "partial" is the one of {@link InstalledChannel} (the Confirm screen uses it too); this class only
 * adds "not known" for a box that did not answer.
 */
public enum ChannelPresence {
    /** The box did not answer: no mark. */
    UNKNOWN,
    /** Not on the box, or only its catalog data (no resource). */
    ABSENT,
    /** Some resources are on the box: the rest can be picked. */
    PARTLY,
    /** All resources are on the box: it cannot be picked. */
    ON_DEVICE;

    public static ChannelPresence of(String channelId, InstalledLibrary library) {
        if (library == null || !library.isKnown()) {
            return UNKNOWN;
        }
        InstalledChannel c = library.find(channelId);
        if (c == null) {
            return ABSENT;
        }
        if (c.isComplete()) {
            return ON_DEVICE;
        }
        return c.isPartial() ? PARTLY : ABSENT;
    }

    public boolean canPick() {
        return this != ON_DEVICE;
    }
}
