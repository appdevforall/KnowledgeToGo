/*
 * ============================================================================
 * Name        : LicenseCatalog.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. All components and all license texts, as the build wrote them.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.domain;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Immutable. Licenses are keyed by {@link License#id()}. */
public final class LicenseCatalog {

    private final List<Component> components;
    private final Map<String, License> licenses;

    public LicenseCatalog(List<Component> components, Map<String, License> licenses) {
        this.components = Collections.unmodifiableList(components);
        this.licenses = Collections.unmodifiableMap(licenses);
    }

    public List<Component> components() { return components; }

    public Map<String, License> licenses() { return licenses; }
}
