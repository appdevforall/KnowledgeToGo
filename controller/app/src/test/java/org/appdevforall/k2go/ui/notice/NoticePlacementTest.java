package org.appdevforall.k2go.ui.notice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** K2GO-686: the start of the card shows when the step opens, and a complete code stays complete. */
public final class NoticePlacementTest {

    private static final int STEPS = 80, MIN = 40;

    /** The code goes from 180 to 400, the card starts at 440 and its first message ends at 490. */
    private static NoticePlacement open(int view, int steps) {
        return NoticePlacement.of(view, steps, 180, 400, 440, 490, MIN);
    }

    @Test public void largeScreen_changesNothing() {
        NoticePlacement p = open(600, STEPS);
        assertFalse(p.hideSteps);
        assertFalse(p.peek);
        assertEquals(0, p.scrollBy);
    }

    @Test public void firstMessageCut_hidesTheCircles() {
        NoticePlacement p = open(450, STEPS);
        assertTrue(p.hideSteps);
        assertFalse(p.peek);
        assertEquals(0, p.scrollBy);
    }

    @Test public void codeComplete_butNoSpaceForTheCard_scrollsAndKeepsTheCode() {
        NoticePlacement p = open(380, STEPS);   // without the circles: code 100 to 320, card at 360
        assertTrue(p.hideSteps);
        assertFalse(p.peek);
        assertEquals(30, p.scrollBy);   // the whole first message, not only the start of the card
    }

    @Test public void codeCut_peeksAndKeepsTheCircles() {
        NoticePlacement p = open(300, STEPS);
        assertFalse(p.hideSteps);
        assertTrue(p.peek);
        assertEquals(0, p.scrollBy);
    }

    @Test public void screenWithNoCircles_neverHidesThem() {
        assertFalse(open(450, 0).hideSteps);
        assertEquals(40, open(450, 0).scrollBy);
    }

    /** At each height: the card shows, and a scroll never cuts a code that was complete. */
    @Test public void everyHeight_showsTheCardOrPeeks() {
        for (int view = 100; view <= 700; view++) {
            NoticePlacement p = open(view, STEPS);
            int up = (p.hideSteps ? STEPS : 0) + p.scrollBy;
            assertTrue("view " + view, p.peek || 440 - up + MIN <= view);
            boolean canShowText = 490 - 180 <= view && 400 - up <= view;
            if (canShowText) assertTrue("view " + view, 490 - up <= view);
            if (p.scrollBy > 0) assertTrue("view " + view, 180 - up >= 0 && 400 - up <= view);
            if (p.peek) assertTrue("view " + view, 400 - up > view);
        }
    }
}
