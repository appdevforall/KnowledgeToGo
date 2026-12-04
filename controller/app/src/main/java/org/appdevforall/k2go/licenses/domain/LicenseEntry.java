/*
 * ============================================================================
 * Name        : LicenseEntry.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. One row of the licenses screen: a component and the licenses to show.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Immutable. {@code licenses} holds only licenses that the user can read ({@link License#canShow()}). */
public final class LicenseEntry {

    private final Component component;
    private final List<License> licenses;

    public LicenseEntry(Component component, List<License> licenses) {
        this.component = component;
        this.licenses = Collections.unmodifiableList(new ArrayList<>(licenses));
    }

    public Component component() { return component; }

    public List<License> licenses() { return licenses; }

    /** The license ids, in order, for example ["Apache-2.0", "MIT"]. Empty when none. */
    public List<String> licenseIds() {
        List<String> ids = new ArrayList<>();
        for (License l : licenses) ids.add(l.id());
        return ids;
    }
}
