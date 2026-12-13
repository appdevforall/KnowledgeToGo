/*
 * ============================================================================
 * Name        : ZimPendingPicks.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-546. The search picks that wait for "Add to selection" on the screen
 *               of one category. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.zimsearch.presentation;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Search picks that wait for "Add to selection" on the screen of one category (K2GO-546).
 * Keys are {@code ZimFile.selectionKey()}. The cart does not change until {@link #applyTo}.
 * The screen owns one instance; leaving it without the button drops the picks.
 */
public final class ZimPendingPicks {
    private final LinkedHashMap<String, Long> add = new LinkedHashMap<>();
    private final Set<String> remove = new HashSet<>();

    /** True when the file shows checked: picked here, or in the cart and not taken out here. */
    public boolean isSelected(String key, boolean inCart) {
        return add.containsKey(key) || (inCart && !remove.contains(key));
    }

    /** One tap on the row of a file that is not an own row of the screen. */
    public void toggle(String key, long bytes, boolean inCart) {
        if (isSelected(key, inCart)) {
            if (add.remove(key) == null) remove.add(key);
        } else if (!remove.remove(key)) {
            add.put(key, bytes);
        }
    }

    /** True when the cart entry {@code key} is taken out here (it must not count in the totals). */
    public boolean isRemoved(String key) {
        return remove.contains(key);
    }

    /** The bytes the button adds for the picks of other files. */
    public long addedBytes() {
        long b = 0;
        for (long v : add.values()) b += v;
        return b;
    }

    /**
     * Takes a pick out when its file becomes an own row of the screen (after a language change):
     * TRUE = picked, FALSE = taken out, null = no pick for this key.
     */
    public Boolean take(String key) {
        if (add.remove(key) != null) return Boolean.TRUE;
        if (remove.remove(key)) return Boolean.FALSE;
        return null;
    }

    /** Forgets the picks of one category, for example when its own screen opens. */
    public void dropCategory(String category) {
        String prefix = category + "|";
        add.keySet().removeIf(k -> k.startsWith(prefix));
        remove.removeIf(k -> k.startsWith(prefix));
    }

    /** Writes the picks into the cart and forgets them. */
    public void applyTo(Map<String, Long> cart) {
        for (String k : remove) cart.remove(k);
        cart.putAll(add);
        remove.clear();
        add.clear();
    }
}
