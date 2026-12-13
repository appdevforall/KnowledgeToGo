/*
 * ============================================================================
 * Name        : ZimSearchUiState.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-546. What one ZIM screen shows for its search box.
 * ============================================================================
 */
package org.appdevforall.k2go.zimsearch.presentation;

import org.appdevforall.k2go.zimsearch.domain.ZimSearchResult;

/** Immutable. {@code result} is null when the box is empty or the catalog is not loaded yet. */
public final class ZimSearchUiState {
    public final String query;
    public final boolean onlyMyLanguage;
    public final String language;
    public final ZimSearchResult result;

    ZimSearchUiState(String query, boolean onlyMyLanguage, String language, ZimSearchResult result) {
        this.query = query;
        this.onlyMyLanguage = onlyMyLanguage;
        this.language = language;
        this.result = result;
    }

    /** The language filter shows only above this many results: a short list needs no filter. */
    static final int FILTER_MIN_RESULTS = 5;

    /** True while the box has text: the screen shows the search results instead of its own list. */
    public boolean searching() {
        return !query.isEmpty();
    }

    /** All matches: categories and files. */
    public int resultCount() {
        return result == null ? 0 : result.categories.size() + result.totalFiles;
    }

    /** The filter shows when the list is long, and stays while it is on, so the user can turn it off. */
    public boolean showLanguageFilter() {
        return result != null && language != null
                && (onlyMyLanguage || resultCount() > FILTER_MIN_RESULTS);
    }
}
