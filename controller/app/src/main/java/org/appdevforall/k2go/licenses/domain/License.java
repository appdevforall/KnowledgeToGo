/*
 * ============================================================================
 * Name        : License.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. One license: its id, name, link and full text.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.domain;

/** Immutable. {@code url} and {@code text} are "" when they are not known, never null. */
public final class License {

    private final String id;
    private final String name;
    private final String url;
    private final String text;

    public License(String id, String name, String url, String text) {
        this.id = id;
        this.name = (name == null || name.isEmpty()) ? id : name;
        this.url = url == null ? "" : url;
        this.text = text == null ? "" : text;
    }

    /** The id that components use to name this license, for example "Apache-2.0". */
    public String id() { return id; }

    public String name() { return name; }

    public String url() { return url; }

    public String text() { return text; }

    /** A license is useful to the user only when it gives its text or a link to it. */
    public boolean canShow() { return !text.isEmpty() || !url.isEmpty(); }
}
