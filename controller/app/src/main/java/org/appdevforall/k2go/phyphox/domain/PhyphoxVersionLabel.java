/*
 * ============================================================================
 * Name        : PhyphoxVersionLabel.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-668. The phyphox version that the module detail shows. The box writes it
 *               (fetch_phyphox.py, version.json); the app keeps no copy.
 * ============================================================================
 */
package org.appdevforall.k2go.phyphox.domain;

import java.util.regex.Pattern;

public final class PhyphoxVersionLabel {

    private PhyphoxVersionLabel() {}

    /** A short version name only: the box file is not trusted text. */
    private static final Pattern SAFE = Pattern.compile("[0-9A-Za-z][0-9A-Za-z.+_-]{0,31}");

    /** The version to show, or null when there is none to show. */
    public static String of(String raw) {
        if (raw == null) return null;
        String v = raw.trim();
        return SAFE.matcher(v).matches() ? v : null;
    }
}
