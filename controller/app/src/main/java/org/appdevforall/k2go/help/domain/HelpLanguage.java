/*
 * ============================================================================
 * Name        : HelpLanguage.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-689. The rule that picks the translated manual for the user's language.
 * ============================================================================
 */
package org.appdevforall.k2go.help.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Picks the translated help manual for a locale (K2GO-689). The translated manuals are named by a
 * BCP-47 tag ({@code es}, later for example {@code pt-BR} or {@code zh-Hant}); English is the source
 * and needs no translated manual.
 *
 * <p>The most specific name wins: language-script-region, language-script, language-region, then
 * the language alone. Old and alternate language codes map to one name ({@code in} = {@code id},
 * {@code iw} = {@code he}, {@code ji} = {@code yi}; Norwegian {@code nb} and {@code nn} read the
 * {@code no} manual, as the app strings do). Pure JVM.
 */
public final class HelpLanguage {

    /** The form of a manual name: a BCP-47 tag (letters, digits, hyphens; never a path). */
    private static final Pattern MANUAL_NAME = Pattern.compile("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*");

    private HelpLanguage() {}

    /** True when {@code name} can name a translated manual (and so a folder): no "/", no "..". */
    public static boolean isManualName(String name) {
        return name != null && MANUAL_NAME.matcher(name).matches();
    }

    /**
     * The name of the translated manual for {@code localeTag}, or null when the user reads the
     * English manual (English locale, no matching manual, or no tag).
     *
     * @param localeTag the effective app locale as a BCP-47 tag (for example {@code "es-MX"})
     * @param available the names of the translated manuals that the app has
     */
    public static String pick(String localeTag, Collection<String> available) {
        if (localeTag == null || available == null || available.isEmpty()) {
            return null;
        }
        String[] parts = localeTag.trim().replace('_', '-').split("-");
        String language = alias(parts[0].toLowerCase(Locale.ROOT));
        if (language.isEmpty() || "en".equals(language)) {
            return null;
        }
        String script = null;
        String region = null;
        for (int i = 1; i < parts.length; i++) {
            String p = parts[i];
            if (script == null && region == null && p.length() == 4) {
                script = p;
            } else if (region == null && (p.length() == 2 || p.length() == 3)) {
                region = p;
            }
        }
        List<String> candidates = new ArrayList<>();
        if (script != null && region != null) candidates.add(language + "-" + script + "-" + region);
        if (script != null) candidates.add(language + "-" + script);
        if (region != null) candidates.add(language + "-" + region);
        candidates.add(language);
        for (String c : candidates) {
            for (String name : available) {
                if (name != null && name.equalsIgnoreCase(c)) {
                    return name;
                }
            }
        }
        return null;
    }

    private static String alias(String language) {
        switch (language) {
            case "in": return "id";
            case "iw": return "he";
            case "ji": return "yi";
            case "nb":
            case "nn": return "no";
            default: return language;
        }
    }
}
