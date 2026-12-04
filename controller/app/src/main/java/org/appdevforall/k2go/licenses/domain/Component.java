/*
 * ============================================================================
 * Name        : Component.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. One third-party (or first-party) component and its licenses.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.domain;

import java.util.Collections;
import java.util.List;

/**
 * Immutable. Text fields are "" when they are not known, never null.
 * {@code licenseIds} name entries of the {@link LicenseCatalog}.
 */
public final class Component {

    /** Id prefix of a native program; the rest of the id is its file name in the APK. */
    public static final String NATIVE_PREFIX = "native:";
    /** Id prefix of an installable module; the rest of the id is its module key. */
    public static final String MODULE_PREFIX = "module:";

    private final String id;
    private final String name;
    private final String version;
    private final String description;
    private final String website;
    private final String sourceUrl;
    private final Group group;
    private final List<String> licenseIds;

    public Component(String id, String name, String version, String description, String website,
                     String sourceUrl, Group group, List<String> licenseIds) {
        this.id = id;
        this.name = (name == null || name.isEmpty()) ? id : name;
        this.version = orEmpty(version);
        this.description = orEmpty(description);
        this.website = orEmpty(website);
        this.sourceUrl = orEmpty(sourceUrl);
        this.group = group;
        this.licenseIds = licenseIds == null ? Collections.emptyList()
                : Collections.unmodifiableList(licenseIds);
    }

    public String id() { return id; }

    public String name() { return name; }

    public String version() { return version; }

    /** The copyright line and short notes. */
    public String description() { return description; }

    public String website() { return website; }

    public String sourceUrl() { return sourceUrl; }

    public Group group() { return group; }

    public List<String> licenseIds() { return licenseIds; }

    /** The same component with another version. */
    public Component withVersion(String newVersion) {
        return new Component(id, name, newVersion, description, website, sourceUrl, group, licenseIds);
    }

    private static String orEmpty(String s) { return s == null ? "" : s; }
}
