/*
 * ============================================================================
 * Name        : ZimCategoryRule.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The category that the Wikipedia & ZIM screens show for one catalog file.
 *               A file shows under its mirror directory (the project folder on the Kiwix
 *               mirror), with one exception: the medical references show together under
 *               "medicine", so the user finds them in one place. The mirror directory does
 *               not change: the download URL still uses it (see ZimSelection). Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.zimcatalog.domain;

import java.util.regex.Pattern;

public final class ZimCategoryRule {
    private ZimCategoryRule() {}

    /** The category key of the medical references. It is not a directory on the mirror. */
    public static final String MEDICINE = "medicine";

    // One alternative per source; <lang> is one token, the date and flavour follow it:
    //   mdwiki_*                             MDWiki                  (directory "other")
    //   wikipedia_<lang>_medicine[_*]        Wikipedia medicine      (directory "wikipedia")
    //   wikem_*                              WikEM                   (directory "other")
    //   zimgit-medicine_*                    zimgit medicine         (directory "other")
    //   libretexts.org_<lang>_med_*          LibreTexts Medicine     (directory "libretexts")
    //   medlineplus.gov_*                    MedlinePlus             (directory "zimit")
    //   nhs.uk_<lang>_medicines_*            NHS medicines           (directory "zimit")
    //   wwwnc.cdc.gov_*                      CDC travelers' health   (directory "zimit")
    private static final Pattern MEDICINE_FILE = Pattern.compile("^("
            + "mdwiki_.+"
            + "|wikipedia_[^_]+_medicine(_.+)?"
            + "|wikem_.+"
            + "|zimgit-medicine_.+"
            + "|libretexts\\.org_[^_]+_med_.+"
            + "|medlineplus\\.gov_.+"
            + "|nhs\\.uk_[^_]+_medicines_.+"
            + "|wwwnc\\.cdc\\.gov_.+"
            + ")\\.zim$");

    /** The category to show for {@code fileName}: "medicine" for a medical reference, else the
     *  mirror directory. A null file name keeps the mirror directory. */
    public static String categoryOf(String mirrorDir, String fileName) {
        if (fileName != null && MEDICINE_FILE.matcher(fileName).matches()) return MEDICINE;
        return mirrorDir;
    }
}
