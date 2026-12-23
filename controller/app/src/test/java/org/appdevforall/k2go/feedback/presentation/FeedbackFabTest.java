package org.appdevforall.k2go.feedback.presentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** K2GO-643: where the feedback button can be. */
public class FeedbackFabTest {

    /** The numbers of a Galaxy A16 in landscape: a bar of 135px on the right side, 45px of margin. */
    @Test
    public void aButtonDraggedToTheEdgeStaysOffTheNavigationBar() {
        assertEquals(2025f, FeedbackFab.within(2300f, 2340, 135, 45f, 135f + 45f), 0f);
    }

    @Test
    public void aPositionInsideTheLimitsDoesNotChange() {
        assertEquals(900f, FeedbackFab.within(900f, 2340, 135, 45f, 180f), 0f);
        assertEquals(45f, FeedbackFab.within(0f, 2340, 135, 45f, 180f), 0f);
    }

    @Test
    public void onAShortScreenTheFirstStripWins() {
        assertEquals(200f, FeedbackFab.within(10f, 400, 135, 200f, 300f), 0f);
    }

    @Test
    public void theSpaceForTheButtonBarGrowsWithTheFont() {
        assertEquals(140, FeedbackFab.buttonBarDp(0.85f));
        assertEquals(140, FeedbackFab.buttonBarDp(1f));
        assertTrue("the bar is 205dp high at a font of 200%", FeedbackFab.buttonBarDp(2f) >= 205);
    }
}
