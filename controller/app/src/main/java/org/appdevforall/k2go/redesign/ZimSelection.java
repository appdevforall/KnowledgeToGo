/*
 * ============================================================================
 * Name        : ZimSelection.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-5042. Single source for resolving a banked ZIM selection ("project|lang|entryKey")
 *               against the offline catalog into its download id + catalog entry. The download id is
 *               "<mirror dir>/<file>" — the contract the server (dash-node, sockets/kiwix.exec.ts) relies on
 *               to build the correct mirror URL (/zim/<mirror dir>/<file>). Kept in one place so the two
 *               builders (ZimPreparingFragment from the cart, ZimProvisioner from the wishlist) can't
 *               drift on the id shape. Label/size formatting stays with each caller (they differ).
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import org.appdevforall.k2go.zimcatalog.domain.ZimCategoryRule;
import org.json.JSONObject;

final class ZimSelection {
    private ZimSelection() {}

    /** A resolved selection: its download id and the catalog entry behind it. */
    static final class Item {
        final String id;         // "<mirror dir>/<file>" — the download id sent to the server (ADFA-5042)
        final String project;    // KiwixCategories key = the shown category (the mirror dir, except "medicine")
        final JSONObject entry;  // catalog entry (creator, flavour, file, size, …)
        Item(String id, String project, JSONObject entry) {
            this.id = id; this.project = project; this.entry = entry;
        }
    }

    /** Resolve a "project|lang|entryKey" selection key against the catalog, or null if it doesn't
     *  resolve. The download id is "&lt;mirror dir&gt;/&lt;file&gt;" — the single source of the server URL
     *  contract; do not build it anywhere else. */
    static Item resolve(JSONObject catalog, String selectionKey) {
        if (catalog == null || selectionKey == null) return null;
        String[] p = selectionKey.split("\\|", 3);   // project | lang | entryKey
        if (p.length < 3) return null;
        String project = p[0];
        JSONObject v = entry(catalog, project, p[1], p[2]);
        if (v == null) {
            // A key saved before the medical files moved to "medicine" names their old category.
            project = ZimCategoryRule.MEDICINE;
            v = entry(catalog, project, p[1], p[2]);
        }
        if (v == null) return null;
        // The URL uses the mirror directory. It differs from the shown category only for a file that
        // the screens group elsewhere (the "medicine" category, ZimCategoryRule); then the entry has "dir".
        String dir = v.optString("dir", project);
        return new Item(dir + "/" + v.optString("file"), project, v);
    }

    private static JSONObject entry(JSONObject catalog, String project, String lang, String entryKey) {
        JSONObject ld = KiwixCatalog.langData(catalog, project, lang);
        return ld != null ? ld.optJSONObject(entryKey) : null;
    }
}
