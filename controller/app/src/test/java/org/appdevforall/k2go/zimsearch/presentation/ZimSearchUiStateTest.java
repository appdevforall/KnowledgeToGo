package org.appdevforall.k2go.zimsearch.presentation;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.appdevforall.k2go.zimsearch.domain.ZimCategory;
import org.appdevforall.k2go.zimsearch.domain.ZimFile;
import org.appdevforall.k2go.zimsearch.domain.ZimSearchResult;
import org.junit.Test;

import java.util.Collections;

/** K2GO-546: the language filter shows only when the result list is long, or while it is on. */
public class ZimSearchUiStateTest {

    private static ZimSearchUiState state(int files, boolean onlyMine) {
        ZimSearchResult r = new ZimSearchResult(Collections.<ZimCategory>emptyList(),
                Collections.<ZimFile>emptyList(), files);
        return new ZimSearchUiState("q", onlyMine, "es", r);
    }

    @Test public void hiddenForAShortList() {
        assertFalse(state(0, false).showLanguageFilter());
        assertFalse(state(ZimSearchUiState.FILTER_MIN_RESULTS, false).showLanguageFilter());
    }

    @Test public void shownForALongList() {
        assertTrue(state(ZimSearchUiState.FILTER_MIN_RESULTS + 1, false).showLanguageFilter());
    }

    @Test public void staysWhileOnSoTheUserCanTurnItOff() {
        assertTrue(state(1, true).showLanguageFilter());
    }

    @Test public void hiddenWithNoSearch() {
        assertFalse(new ZimSearchUiState("", false, "es", null).showLanguageFilter());
    }
}
