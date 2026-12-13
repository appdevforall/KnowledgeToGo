/*
 * ============================================================================
 * Name        : ZimSearchViewModel.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-546. The search box state of one ZIM screen, over the one search use case.
 * ============================================================================
 */
package org.appdevforall.k2go.zimsearch.presentation;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.appdevforall.k2go.zimsearch.domain.SearchZimCatalogUseCase;
import org.appdevforall.k2go.zimsearch.domain.ZimCatalogSource;
import org.appdevforall.k2go.zimsearch.domain.ZimSearchResult;

/**
 * Each screen has its own instance (its own query), and all instances use the same rule. The
 * language is the wizard's content language: the screen passes it in, this class keeps no copy of
 * its source. The search runs on the main thread: the catalog has a few thousand rows.
 */
public class ZimSearchViewModel extends ViewModel {

    /** Files shown at first, and added by each "Load more". */
    public static final int PAGE = 50;

    private ZimCatalogSource source;
    private SearchZimCatalogUseCase search;
    private String query = "";
    private String language;
    private boolean onlyMyLanguage;
    private int limit = PAGE;
    private final MutableLiveData<ZimSearchUiState> state =
            new MutableLiveData<>(new ZimSearchUiState("", false, null, null));

    public LiveData<ZimSearchUiState> state() { return state; }

    public void setSource(ZimCatalogSource source) {
        if (source == this.source) return;
        this.source = source;
        search = null;   // built at the first search, so a screen that never searches pays nothing
        publish();
    }

    public void setLanguage(String language) {
        this.language = language;
        publish();
    }

    public void setQuery(String text) {
        String q = text == null ? "" : text.trim();
        if (q.equals(query)) return;
        query = q;
        limit = PAGE;
        publish();
    }

    public void setOnlyMyLanguage(boolean on) {
        if (on == onlyMyLanguage) return;
        onlyMyLanguage = on;
        limit = PAGE;
        publish();
    }

    public void showMore() {
        limit += PAGE;
        publish();
    }

    /** Draw again with the same query, for example after the selection changed. */
    public void refresh() {
        publish();
    }

    private void publish() {
        ZimSearchResult result = null;
        if (!query.isEmpty() && source != null) {
            if (search == null) search = new SearchZimCatalogUseCase(source);
            result = search.search(query, onlyMyLanguage ? language : null, language, limit);
        }
        state.setValue(new ZimSearchUiState(query, onlyMyLanguage, language, result));
    }
}
