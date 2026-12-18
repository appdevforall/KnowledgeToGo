/*
 * ============================================================================
 * Name        : LocalMirrorUrl.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The base URL of a local rootfs mirror, as a developer writes
 *               it in the marker file. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.rootfs.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The value goes into a URL and into the meta4 XML, so only a plain http or https base passes:
 * a host, an optional port and an optional path. No user info, query, fragment, space, quote or
 * XML character. An allow list, not a deny list.
 */
public final class LocalMirrorUrl {

    static final int MAX_LENGTH = 200;

    private static final Pattern ALLOWED =
            Pattern.compile("https?://[A-Za-z0-9.-]+(?::([0-9]{1,5}))?(?:/[A-Za-z0-9._~/-]*)?");

    private LocalMirrorUrl() {}

    /** The base without a trailing slash, or null when the value is not a safe base URL. */
    public static String parse(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim();
        if (v.isEmpty() || v.length() > MAX_LENGTH) {
            return null;
        }
        Matcher m = ALLOWED.matcher(v);
        if (!m.matches() || (m.group(1) != null && Integer.parseInt(m.group(1)) > 65535)) {
            return null;
        }
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        return v;
    }

    /**
     * The safe base of a meta4 URL ({@code <base>/<pointer>.meta4}), or null. The download side
     * takes the mirror from the URL it was given, so it does not read the marker a second time.
     */
    public static String baseOf(String meta4Url) {
        if (meta4Url == null) {
            return null;
        }
        int slash = meta4Url.lastIndexOf('/');
        return slash > 0 ? parse(meta4Url.substring(0, slash)) : null;
    }
}
