/*
 * ============================================================================
 * Name        : InstalledZimPicks.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-678. Removes from the ZIM selection each file that the
 *               box already has (or has in a newer version).
 * ============================================================================
 */
package org.appdevforall.k2go.installed.presentation;

import org.appdevforall.k2go.installed.domain.InstalledSet;
import org.appdevforall.k2go.installed.domain.ZimPresence;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Map;

/**
 * A pick made in an earlier visit can be on the box now (a download ended, a Clone, a restore).
 * Both Get more screens call this when a new box read comes, so the selection, its size and the
 * Review button never count a file that is on the device.
 */
public final class InstalledZimPicks {

    private InstalledZimPicks() {}

    /** @param cart the selection, keyed "category|lang|entryKey"; changed in place */
    public static void dropFrom(Map<String, Long> cart, JSONObject catalog, InstalledSet installed) {
        if (cart == null || catalog == null || installed == null || !installed.isKnown()) return;
        for (Iterator<String> it = cart.keySet().iterator(); it.hasNext(); ) {
            String[] parts = it.next().split("\\|", 3);
            if (parts.length < 3) continue;
            JSONObject langs = catalog.optJSONObject(parts[0]);
            JSONObject entries = langs == null ? null : langs.optJSONObject(parts[1]);
            JSONObject entry = entries == null ? null : entries.optJSONObject(parts[2]);
            if (entry != null && !ZimPresence.of(entry.optString("file"), installed).canPick()) it.remove();
        }
    }
}
