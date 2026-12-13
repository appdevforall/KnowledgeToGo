/*
 * ============================================================================
 * Name        : ZimCategory.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-546. One content category of the Kiwix catalog (a mirror project folder).
 * ============================================================================
 */
package org.appdevforall.k2go.zimsearch.domain;

/** Immutable. {@code key} is the mirror project folder, for example "stack_exchange". */
public final class ZimCategory {
    public final String key;
    public final String title;
    public final String subtitle;

    public ZimCategory(String key, String title, String subtitle) {
        this.key = key;
        this.title = title == null ? key : title;
        this.subtitle = subtitle == null ? "" : subtitle;
    }
}
