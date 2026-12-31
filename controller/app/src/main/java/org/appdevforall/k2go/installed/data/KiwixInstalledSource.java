/*
 * ============================================================================
 * Name        : KiwixInstalledSource.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-678. The ZIM files of the box, from dash-node
 *               GET /kiwix/library (complete files only, since dash-node 1.7.2).
 * ============================================================================
 */
package org.appdevforall.k2go.installed.data;

import org.appdevforall.k2go.installed.domain.InstalledContentSource;
import org.appdevforall.k2go.installed.domain.InstalledSet;
import org.appdevforall.k2go.redesign.KiwixClient;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Reads the box each time; keeps no copy. A box that does not answer gives "not known". */
public final class KiwixInstalledSource implements InstalledContentSource {

    @Override
    public InstalledSet read() {
        try {
            // A box older than dash-node 1.7.2 lists a half file as a complete one: its answer is "not known".
            if (KiwixClient.partialsNow() == null) return InstalledSet.unknown();
            JSONArray rows = KiwixClient.libraryNow();
            List<InstalledSet.Item> items = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject o = rows.optJSONObject(i);
                if (o != null) items.add(new InstalledSet.Item(o.optString("name", ""), o.optLong("bytes", 0L)));
            }
            return InstalledSet.of(items);
        } catch (Exception e) {
            return InstalledSet.unknown();
        }
    }
}
