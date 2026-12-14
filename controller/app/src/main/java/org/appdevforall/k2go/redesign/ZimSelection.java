/*
 * ============================================================================
 * Name        : ZimSelection.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-5042. Single source for resolving a banked ZIM selection ("project|lang|entryKey")
 *               against the offline catalog into its download id + catalog entry. The download id is
 *               "<mirror dir>/<file>" — the contract the server (dash-node, sockets/kiwix.exec.ts) relies on
 *               to build the correct mirror URL (/zim/<mirror dir>/<file>). Kept in one place: the
 *               one builder is ZimProvisioner (the cart reaches it through the wishlist). Label and
 *               size formatting stay with the caller.
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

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
            // The key names the category of the file when it was saved, and the category rule
            // (ZimCategoryRule) can move a file between categories in a later release.
            project = movedTo(catalog, p[0], p[1], p[2]);
            v = project != null ? entry(catalog, project, p[1], p[2]) : null;
        }
        if (v == null) return null;
        // The URL uses the mirror directory. It differs from the shown category only for a file that
        // the screens group elsewhere (the "medicine" category, ZimCategoryRule); then the entry has "dir".
        String dir = v.optString("dir", project);
        return new Item(dir + "/" + v.optString("file"), project, v);
    }

    /** The category that now holds the entry of a key whose saved category does not, or null.
     *  First choice: the entry whose mirror directory is the saved category (the file moved into a
     *  category such as "medicine"). Else the only category that has this language and entry key
     *  (the file moved out). Two or more candidates are not sure, so the result is then null. */
    private static String movedTo(JSONObject catalog, String saved, String lang, String entryKey) {
        String only = null;
        int found = 0;
        for (java.util.Iterator<String> it = catalog.keys(); it.hasNext(); ) {
            String category = it.next();
            if (category.equals(saved)) continue;
            JSONObject v = entry(catalog, category, lang, entryKey);
            if (v == null) continue;
            if (saved.equals(v.optString("dir"))) return category;
            only = category;
            found++;
        }
        return found == 1 ? only : null;
    }

    private static JSONObject entry(JSONObject catalog, String project, String lang, String entryKey) {
        JSONObject ld = KiwixCatalog.langData(catalog, project, lang);
        return ld != null ? ld.optJSONObject(entryKey) : null;
    }
}
