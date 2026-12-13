/*
 * ============================================================================
 * Name        : ZimCatalogSource.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-546. Port: the categories and files of the one Kiwix catalog.
 * ============================================================================
 */
package org.appdevforall.k2go.zimsearch.domain;

import java.util.List;

/** Read-only view of the catalog. The implementation keeps no second copy of the catalog data. */
public interface ZimCatalogSource {
    /** The known categories, in a fixed order. */
    List<ZimCategory> categories();

    /** All files, in every language, in catalog order. */
    List<ZimFile> files();
}
