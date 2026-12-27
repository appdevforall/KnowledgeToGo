/*
 * ============================================================================
 * Name        : HelpLanguage.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-689. The rule that picks the translated manual for the user's language.
 * ============================================================================
 */
package org.appdevforall.k2go.help.domain;

import org.appdevforall.k2go.applang.domain.LanguageCodes;

import java.util.ArrayList;
import java.util.Arrays;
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
 * the language alone. A manual is named by the code that the app ships
 * ({@link LanguageCodes#appTag}: {@code in} = {@code id}, {@code iw} = {@code he}, {@code ji} =
 * {@code yi}, {@code no} = {@code nb}), so the app strings and the manual use one table. A Chinese
 * tag with no script gets the script of its region (TW, HK, MO: {@code zh-Hant}; else Simplified,
 * whose manual has the app code {@code zh-CN}). Pure JVM.
 */
public final class HelpLanguage {

    /** The form of a manual name: a BCP-47 tag (letters, digits, hyphens; never a path). */
    private static final Pattern MANUAL_NAME = Pattern.compile("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*");

    /** Regions where Chinese is written in Traditional characters (the likely script, as Android uses). */
    private static final List<String> TRADITIONAL_CHINESE_REGIONS = Arrays.asList("TW", "HK", "MO");

    /** The name of the Simplified Chinese manual: the app code of its strings (values-zh-rCN). */
    private static final String SIMPLIFIED_CHINESE = "zh-CN";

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
        String[] parts = LanguageCodes.appTag(localeTag.trim().replace('_', '-')).split("-");
        String language = parts[0].toLowerCase(Locale.ROOT);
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
        if ("zh".equals(language) && script == null) {
            script = region != null && TRADITIONAL_CHINESE_REGIONS.contains(region.toUpperCase(Locale.ROOT))
                    ? "Hant" : "Hans";
        }
        List<String> candidates = new ArrayList<>();
        if (script != null && region != null) candidates.add(language + "-" + script + "-" + region);
        if (script != null) candidates.add(language + "-" + script);
        if (region != null) candidates.add(language + "-" + region);
        if ("zh".equals(language) && "Hans".equalsIgnoreCase(script)) candidates.add(SIMPLIFIED_CHINESE);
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
}
