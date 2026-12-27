package org.appdevforall.k2go.redesign;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ListSheetHeightTest {
    @Test public void tallScreenKeepsTheFraction() {
        assertEquals(320, ListSheetHeight.of(320, 209, 760));
    }

    @Test public void shortScreenGrowsToOneRow() {
        assertEquals(209, ListSheetHeight.of(144, 209, 336));
    }

    @Test public void neverTallerThanTheWindow() {
        assertEquals(200, ListSheetHeight.of(144, 277, 200));
    }
}
