/*
 * ============================================================================
 * Name        : InstalledSet.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-678. What one read of the box found: the installed files,
 *               or "not known" when the box did not answer.
 * ============================================================================
 */
package org.appdevforall.k2go.installed.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable. A failed read is {@link #unknown()}, never an empty set: an empty set says
 * "nothing is installed", and the screens would then offer content that is already there.
 */
public final class InstalledSet {

    /** One installed item: its file name (or id) and its size in bytes. */
    public static final class Item {
        public final String name;
        public final long bytes;

        public Item(String name, long bytes) {
            this.name = name;
            this.bytes = Math.max(0L, bytes);
        }
    }

    private static final InstalledSet UNKNOWN = new InstalledSet(false, Collections.emptyList());
    private static final InstalledSet EMPTY = new InstalledSet(true, Collections.emptyList());

    private final boolean known;
    private final List<Item> items;

    private InstalledSet(boolean known, List<Item> items) {
        this.known = known;
        this.items = items;
    }

    public static InstalledSet unknown() {
        return UNKNOWN;
    }

    /** Known and empty: for example a setup wizard, where the content is new or replaced. */
    public static InstalledSet empty() {
        return EMPTY;
    }

    public static InstalledSet of(List<Item> items) {
        List<Item> copy = new ArrayList<>();
        if (items != null) {
            for (Item i : items) {
                if (i != null && i.name != null && !i.name.isEmpty()) {
                    copy.add(i);
                }
            }
        }
        return new InstalledSet(true, Collections.unmodifiableList(copy));
    }

    public boolean isKnown() {
        return known;
    }

    public List<Item> items() {
        return items;
    }
}
