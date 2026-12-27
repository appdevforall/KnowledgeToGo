/*
 * ============================================================================
 * Name        : HelpEntry.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-410, K2GO-689. The viewer path of the manual page for a (topic, language) pair.
 * ============================================================================
 */
package org.appdevforall.k2go.help.domain;

/**
 * Resolves the manual page for a (topic, language) pair: the two axes of the in-app help content.
 * Returns a path under the viewer's same-origin host; the viewer prefixes
 * {@code https://appassets.androidplatform.net/}.
 *
 * <p>English is the bundled manual in {@code assets/help/} ({@code assets/help/<page>}). A translated
 * manual is served under {@code help/<language>/<page>}: the viewer serves each file of that path
 * from the translation, else from the English manual (the shared skin, and any page that has no
 * translation). This is the one place that maps the language to a path; the {@link HelpTopic}
 * callers do not change. The box-served tier-3 route lives in {@link Tier3DocsUrl}.
 */
public final class HelpEntry {

    /** The path prefix of the English manual (the bundled assets). */
    public static final String ENGLISH_PREFIX = "assets/help/";

    /** The path prefix of the translated manuals; the language name follows. */
    public static final String TRANSLATED_PREFIX = "help/";

    private HelpEntry() {}

    /**
     * The viewer path of a topic page.
     *
     * @param topic          the content axis; null resolves to {@link HelpTopic#HOME}
     * @param manualLanguage the translated manual to use (from {@link HelpLanguage#pick}), or null
     *                       or empty for the English manual
     */
    public static String urlPath(HelpTopic topic, String manualLanguage) {
        HelpTopic t = (topic != null) ? topic : HelpTopic.HOME;
        if (manualLanguage == null || manualLanguage.isEmpty()) {
            return ENGLISH_PREFIX + t.fileName();
        }
        return TRANSLATED_PREFIX + manualLanguage + "/" + t.fileName();
    }
}
