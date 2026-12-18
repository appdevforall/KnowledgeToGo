/*
 * ============================================================================
 * Name        : MetalinkUrls.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : A Metalink whose <url> elements all name one source: the
 *               local rootfs mirror. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.download.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The meta4 on a mirror is a byte-identical copy of the R2 file, so its {@code <url>} elements
 * still name R2. The app points them at the mirror in its own copy; the size and the hashes stay
 * unchanged. The caller gives a validated base and a signed file name: no XML escaping is needed.
 */
public final class MetalinkUrls {

    private static final Pattern URL = Pattern.compile(
            "(<(?:[\\w.-]+:)?url\\b[^>]*>)[^<]*(</(?:[\\w.-]+:)?url\\s*>)",
            Pattern.CASE_INSENSITIVE);

    private MetalinkUrls() {}

    /** The same Metalink with every {@code <url>} set to {@code base/fileName}, or null when it has none. */
    public static String pointAt(String metalinkXml, String base, String fileName) {
        if (metalinkXml == null || base == null || fileName == null) {
            return null;
        }
        Matcher m = URL.matcher(metalinkXml);
        if (!m.find()) {
            return null;
        }
        return m.replaceAll("$1" + Matcher.quoteReplacement(base + "/" + fileName) + "$2");
    }
}
