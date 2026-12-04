/*
 * ============================================================================
 * Name        : LicenseSection.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. One section of the licenses screen.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.domain;

import java.util.Collections;
import java.util.List;

/** Immutable. Never empty: the use case drops a section that has no entry. */
public final class LicenseSection {

    private final Group group;
    private final List<LicenseEntry> entries;

    public LicenseSection(Group group, List<LicenseEntry> entries) {
        this.group = group;
        this.entries = Collections.unmodifiableList(entries);
    }

    public Group group() { return group; }

    public List<LicenseEntry> entries() { return entries; }
}
