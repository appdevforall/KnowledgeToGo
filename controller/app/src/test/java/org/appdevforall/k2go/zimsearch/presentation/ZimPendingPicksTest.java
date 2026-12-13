package org.appdevforall.k2go.zimsearch.presentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.LinkedHashMap;

/** K2GO-546: on the screen of one category, every search pick waits for "Add to selection". */
public class ZimPendingPicksTest {

    private static final String SE = "stack_exchange|en|chemistry";
    private static final String OLD = "other|es|ecured";

    @Test public void aPickWaitsForTheButton() {
        ZimPendingPicks p = new ZimPendingPicks();
        LinkedHashMap<String, Long> cart = new LinkedHashMap<>();
        p.toggle(SE, 401L, false);
        assertTrue(p.isSelected(SE, false));
        assertEquals(401L, p.addedBytes());
        assertTrue("the cart does not change before the button", cart.isEmpty());
        p.applyTo(cart);
        assertEquals(Long.valueOf(401L), cart.get(SE));
        assertEquals(0L, p.addedBytes());
    }

    @Test public void takeOutACartFileOnlyOnTheButton() {
        ZimPendingPicks p = new ZimPendingPicks();
        LinkedHashMap<String, Long> cart = new LinkedHashMap<>();
        cart.put(OLD, 3000L);
        p.toggle(OLD, 3000L, true);
        assertFalse(p.isSelected(OLD, true));
        assertTrue(p.isRemoved(OLD));
        assertTrue("the cart does not change before the button", cart.containsKey(OLD));
        assertEquals("a removal adds nothing", 0L, p.addedBytes());
        p.applyTo(cart);
        assertFalse(cart.containsKey(OLD));
    }

    @Test public void aSecondTapUndoesTheFirst() {
        ZimPendingPicks p = new ZimPendingPicks();
        p.toggle(SE, 401L, false);
        p.toggle(SE, 401L, false);
        assertFalse(p.isSelected(SE, false));
        p.toggle(OLD, 3000L, true);
        p.toggle(OLD, 3000L, true);
        assertTrue(p.isSelected(OLD, true));
        assertFalse(p.isRemoved(OLD));
    }

    @Test public void takeMovesAPickToAnOwnRow() {
        ZimPendingPicks p = new ZimPendingPicks();
        p.toggle(SE, 401L, false);
        p.toggle(OLD, 3000L, true);
        assertEquals(Boolean.TRUE, p.take(SE));
        assertEquals(Boolean.FALSE, p.take(OLD));
        assertNull(p.take(SE));
        assertEquals(0L, p.addedBytes());
    }

    @Test public void dropCategoryForgetsOnlyThatCategory() {
        ZimPendingPicks p = new ZimPendingPicks();
        p.toggle(SE, 401L, false);
        p.toggle(OLD, 3000L, true);
        p.toggle("stack_exchange_extra|en|x", 5L, false);   // a key with the same start, other category
        p.dropCategory("other");
        assertFalse(p.isRemoved(OLD));
        assertTrue(p.isSelected(OLD, true));
        p.dropCategory("stack_exchange");
        assertFalse(p.isSelected(SE, false));
        assertTrue("the prefix is the whole category key", p.isSelected("stack_exchange_extra|en|x", false));
        assertEquals(5L, p.addedBytes());
    }
}
