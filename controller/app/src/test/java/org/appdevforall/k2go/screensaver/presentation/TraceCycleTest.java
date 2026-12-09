package org.appdevforall.k2go.screensaver.presentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TraceCycleTest {

    private static final int LETTERS = 13;   // "Knowledge to Go" without spaces

    @Test
    public void oneCycleIsTwentyTwoAndAHalfSeconds() {
        assertEquals(22.5f, TraceCycle.CYCLE, 0f);
        assertEquals(0L, TraceCycle.cycleIndex(22.4));
        assertEquals(1L, TraceCycle.cycleIndex(22.5));
        assertEquals(1.0, TraceCycle.phase(23.5), 1e-9);
    }

    @Test
    public void theLogoDrawsThenHoldsThenErases() {
        assertEquals(0f, TraceCycle.logoDrawn(0, 0f, 1f), 0f);
        assertEquals(1f, TraceCycle.logoDrawn(TraceCycle.LOGO, 0f, 1f), 0f);
        assertEquals(0f, TraceCycle.logoErased(TraceCycle.HOLD_END - 0.1), 0f);
        assertEquals(1f, TraceCycle.logoErased(TraceCycle.HOLD_END + TraceCycle.ERASE), 0f);
    }

    @Test
    public void aLateLogoLineWaitsForItsStart() {
        assertEquals(0f, TraceCycle.logoDrawn(0.5 * TraceCycle.LOGO, 0.55f, 0.3f), 0f);
        assertEquals(1f, TraceCycle.logoDrawn(0.85 * TraceCycle.LOGO, 0.55f, 0.3f), 0f);
    }

    @Test
    public void lettersWriteFromLeftToRight() {
        double u = TraceCycle.NAME_START + 0.5;
        assertTrue(TraceCycle.letterDrawn(u, 0) > TraceCycle.letterDrawn(u, 5));
    }

    @Test
    public void aLetterFillsOnlyAfterItsOutlineAndClearsWhenItErases() {
        assertEquals(0f, TraceCycle.letterFill(TraceCycle.NAME_START + TraceCycle.LETTER - 0.01, 0), 0f);
        assertEquals(1f, TraceCycle.letterFill(10, 0), 0f);
        assertEquals(0f, TraceCycle.letterFill(TraceCycle.HOLD_END + TraceCycle.ERASE, 0), 0f);
    }

    @Test
    public void everyLetterIsErasedBeforeTheBlankPart() {
        double blank = TraceCycle.HOLD_END + TraceCycle.ERASE;
        for (int i = 0; i < LETTERS; i++) assertEquals(1f, TraceCycle.letterErased(blank, i), 0f);
    }

    @Test
    public void theDrawingEndsBeforeTheHold() {
        assertTrue(TraceCycle.drawEnd(LETTERS) < TraceCycle.HOLD_END);
    }

    @Test
    public void theImageIsStillDuringTheHoldAndTheBlankPart() {
        assertTrue(TraceCycle.isAnimating(1.0, LETTERS));
        assertFalse(TraceCycle.isAnimating(12.0, LETTERS));
        assertTrue(TraceCycle.isAnimating(17.0, LETTERS));
        assertFalse(TraceCycle.isAnimating(21.0, LETTERS));
        assertTrue(TraceCycle.isBlank(21.0));
    }

    @Test
    public void theWaitEndsAtTheNextChange() {
        assertEquals(0.0, TraceCycle.secondsUntilNextChange(1.0, LETTERS), 0.0);
        assertEquals(4.0, TraceCycle.secondsUntilNextChange(12.0, LETTERS), 1e-9);
        assertEquals(1.5, TraceCycle.secondsUntilNextChange(21.0, LETTERS), 1e-9);
    }
}
