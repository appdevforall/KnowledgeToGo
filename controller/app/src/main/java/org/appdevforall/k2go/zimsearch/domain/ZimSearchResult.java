/*
 * ============================================================================
 * Name        : ZimSearchResult.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-546. The categories and files that match one search.
 * ============================================================================
 */
package org.appdevforall.k2go.zimsearch.domain;

import java.util.Collections;
import java.util.List;

/** Immutable. {@code files} holds at most the requested limit; {@code totalFiles} counts all matches. */
public final class ZimSearchResult {
    public final List<ZimCategory> categories;
    public final List<ZimFile> files;
    public final int totalFiles;

    public ZimSearchResult(List<ZimCategory> categories, List<ZimFile> files, int totalFiles) {
        this.categories = Collections.unmodifiableList(categories);
        this.files = Collections.unmodifiableList(files);
        this.totalFiles = totalFiles;
    }

    public boolean isEmpty() {
        return categories.isEmpty() && totalFiles == 0;
    }

    public boolean hasMoreFiles() {
        return files.size() < totalFiles;
    }
}
