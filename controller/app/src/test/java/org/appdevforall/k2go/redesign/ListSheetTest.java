package org.appdevforall.k2go.redesign;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ListSheetTest {
    @Test public void tallScreenKeepsTheFraction() {
        assertEquals(320, ListSheet.height(320, 209, 760));
    }

    @Test public void shortScreenGrowsToOneRow() {
        assertEquals(209, ListSheet.height(144, 209, 336));
    }

    @Test public void neverTallerThanTheFreeSpace() {
        assertEquals(136, ListSheet.height(144, 277, 136));
    }
}
