/*
 * ============================================================================
 * Name        : LanguageCodes.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-693. The one table of language-code aliases between the app, the
 *               Kiwix catalog and the help tooltips.
 * ============================================================================
 */
package org.appdevforall.k2go.applang.domain;

import java.util.Locale;

/**
 * The one table of language codes that are not the same in each consumer (K2GO-693).
 * For example Norwegian Bokmal: phones ask for {@code nb}, app versions before K2GO-693
 * stored {@code no}, the Kiwix catalog files use {@code nb}, and the help tooltips
 * ({@code help.db}, built from {@code tools/help/i18n/*.po}) use {@code no}.
 *
 * <p>A code with no row is the same in every consumer. Each method takes a full tag
 * ({@code "nb-NO"}, {@code "zh-Hant-TW"}) or a bare code, in any case. Pure JVM.
 *
 * <p>The box home page has its own alias table ({@code LANG_ALIASES} in
 * {@code static/site/js/app.js}): the browser, not the app, selects that file.
 * {@code tools/i18n/validate_i18n.py} checks that each app language has a page there.
 */
public final class LanguageCodes {

    /** {code that a phone, a catalog or an old app version can give, app, catalog, help}. */
    private static final String[][] ALIASES = {
        {"nb", "nb", "nb", "no"},
        {"no", "nb", "nb", "no"},
        {"nn", "nn", "nn", "no"},
        {"id", "id", "id", "in"},
        {"in", "id", "id", "in"},
        {"iw", "he", "he", "he"},
        {"he", "he", "he", "he"},
        {"ji", "yi", "yi", "yi"},
        {"yi", "yi", "yi", "yi"},
    };

    /**
     * {code, script of the app text}: the app writes the script in the tag, because some phones
     * complete a bare {@code sr} as Latin (Huawei EMUI 9) and showed Latin for the Cyrillic
     * picker entry.
     */
    private static final String[][] APP_SCRIPT = {
        {"sr", "Cyrl"},
    };

    private static final int APP = 1;
    private static final int CATALOG = 2;
    private static final int HELP = 3;

    private LanguageCodes() {
    }

    /**
     * The tag that the app ships for a stored or asked tag: the language subtag changes
     * ({@code "no" -> "nb"}, {@code "no-NO" -> "nb-NO"}), and a language with an app script
     * gets it when the tag has no script ({@code "sr" -> "sr-Cyrl"}; {@code "sr-Latn"} stays).
     * Null or blank gives "".
     */
    public static String appTag(String tag) {
        if (isBlank(tag)) return "";
        String t = tag.trim();
        String base = base(t);
        String mapped = column(base, APP);
        String rest = t.substring(base.length());
        for (String[] row : APP_SCRIPT) {
            if (row[0].equals(mapped) && !rest.matches("[-_][A-Za-z]{4}([-_].*)?")) {
                rest = "-" + row[1] + rest;
            }
        }
        return mapped + rest;
    }

    /** The base code of the Kiwix catalog ({@code "no" -> "nb"}, {@code "iw" -> "he"}). */
    public static String catalog(String tag) {
        return column(base(tag), CATALOG);
    }

    /**
     * The language that a catalog file belongs to, from the code in the catalog: an old code
     * joins its language ({@code "no" -> "nb"}: the Norwegian Gutenberg file), any other code
     * stays as it is, also with a script or region ({@code "zh-hant"}), so files of different
     * writing systems do not mix.
     */
    public static String catalogFile(String code) {
        if (isBlank(code)) return "";
        String c = code.trim().toLowerCase(Locale.ROOT);
        return c.contains("-") || c.contains("_") ? c : column(c, CATALOG);
    }

    /** The base code of the help tooltips ({@code "nb" -> "no"}, {@code "id" -> "in"}). */
    public static String help(String tag) {
        return column(base(tag), HELP);
    }

    /** The language subtag, lower case: {@code "ru-RU" -> "ru"}, {@code "nb_NO" -> "nb"}. */
    public static String base(String tag) {
        if (isBlank(tag)) return "";
        return tag.trim().split("[-_]")[0].toLowerCase(Locale.ROOT);
    }

    private static String column(String base, int col) {
        for (String[] row : ALIASES) {
            if (row[0].equals(base)) return row[col];
        }
        return base;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
