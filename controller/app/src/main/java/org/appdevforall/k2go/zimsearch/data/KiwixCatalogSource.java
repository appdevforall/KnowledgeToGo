/*
 * ============================================================================
 * Name        : KiwixCatalogSource.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-546. Reads the loaded KiwixCatalog as the domain port of the ZIM search.
 * ============================================================================
 */
package org.appdevforall.k2go.zimsearch.data;

import org.appdevforall.k2go.redesign.KiwixCategories;
import org.appdevforall.k2go.zimsearch.domain.ZimCatalogSource;
import org.appdevforall.k2go.zimsearch.domain.ZimCategory;
import org.appdevforall.k2go.zimsearch.domain.ZimFile;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * An adapter over the catalog object that {@code KiwixCatalog.getOrFetch} gives: the shape is
 * {@code catalog[category][lang][entryKey] = {creator, flavour, size, ...}}. The categories come
 * from {@link KiwixCategories}. Both stay the only sources: this class reads them, once per
 * catalog object, and keeps nothing after the screen drops it.
 */
public final class KiwixCatalogSource implements ZimCatalogSource {

    private final List<ZimCategory> categories;
    private final List<ZimFile> files;

    public KiwixCatalogSource(JSONObject catalog, KiwixCategories.Names names) {
        List<ZimCategory> cats = new ArrayList<>();
        for (KiwixCategories.Category c : KiwixCategories.ALL) {
            cats.add(new ZimCategory(c.key, names.title(c.key), names.subtitle(c.key)));
        }
        this.categories = Collections.unmodifiableList(cats);
        this.files = Collections.unmodifiableList(readFiles(catalog));
    }

    @Override public List<ZimCategory> categories() { return categories; }

    @Override public List<ZimFile> files() { return files; }

    private static List<ZimFile> readFiles(JSONObject catalog) {
        List<ZimFile> out = new ArrayList<>();
        if (catalog == null) return out;
        for (Iterator<String> ci = catalog.keys(); ci.hasNext(); ) {
            String category = ci.next();
            JSONObject langs = catalog.optJSONObject(category);
            if (langs == null) continue;
            for (Iterator<String> li = langs.keys(); li.hasNext(); ) {
                String lang = li.next();
                JSONObject entries = langs.optJSONObject(lang);
                if (entries == null) continue;
                for (Iterator<String> ei = entries.keys(); ei.hasNext(); ) {
                    String key = ei.next();
                    JSONObject v = entries.optJSONObject(key);
                    if (v == null) continue;
                    out.add(new ZimFile(category, lang, key, v.optString("creator"), v.optString("flavour"),
                            v.optLong("size", 0L), v.optString("file")));
                }
            }
        }
        return out;
    }
}
