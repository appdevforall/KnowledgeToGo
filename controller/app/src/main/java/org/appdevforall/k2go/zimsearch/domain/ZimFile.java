/*
 * ============================================================================
 * Name        : ZimFile.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-546. One downloadable ZIM file of the Kiwix catalog.
 * ============================================================================
 */
package org.appdevforall.k2go.zimsearch.domain;

/**
 * Immutable. {@code category}, {@code lang} and {@code entryKey} together name the file in the
 * catalog, the same three parts as the selection key "category|lang|entryKey".
 */
public final class ZimFile {
    public final String category;
    public final String lang;
    public final String entryKey;
    public final String creator;
    public final String flavour;
    public final long bytes;
    /** K2GO-678: the catalog file name ("wikipedia_es_all_maxi_2027-01.zim"), or "" when not known. */
    public final String file;

    public ZimFile(String category, String lang, String entryKey, String creator, String flavour, long bytes) {
        this(category, lang, entryKey, creator, flavour, bytes, "");
    }

    public ZimFile(String category, String lang, String entryKey, String creator, String flavour, long bytes,
                   String file) {
        this.file = file == null ? "" : file;
        this.category = category;
        this.lang = lang;
        this.entryKey = entryKey;
        this.creator = creator == null ? "" : creator;
        this.flavour = flavour == null ? "" : flavour;
        this.bytes = Math.max(0L, bytes);
    }

    /** The selection key of this file: "category|lang|entryKey". */
    public String selectionKey() {
        return category + "|" + lang + "|" + entryKey;
    }
}
