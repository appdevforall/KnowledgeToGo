/*
 * ============================================================================
 * Name        : LeftoverGroup.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-545. Pure rule: is a Wi-Fi Direct group that runs at app start one that this
 *               app left behind? The system keeps the group when the process that made it dies.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.domain;

/** See the file header. */
public final class LeftoverGroup {

    private LeftoverGroup() {}

    /**
     * Only a group that this phone owns, with a name that this app uses, is ours. The full name decides,
     * not the prefix: another build of the app on the same phone has its own name.
     */
    public static boolean isOurs(boolean groupOwner, String groupName, String... ownNames) {
        if (!groupOwner || groupName == null) return false;
        for (String own : ownNames) {
            if (groupName.equals(own)) return true;
        }
        return false;
    }
}
