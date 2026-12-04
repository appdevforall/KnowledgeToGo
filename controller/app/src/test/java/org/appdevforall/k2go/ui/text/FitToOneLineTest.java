package org.appdevforall.k2go.ui.text;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class FitToOneLineTest {

    private static final float DELTA = 0.001f;

    @Test
    public void keepsNormalSizeWhenTextFits() {
        assertEquals(48f, FitToOneLine.size(48f, 600f, 840f, 0.75f), DELTA);
    }

    @Test
    public void keepsNormalSizeWhenTextFitsExactly() {
        assertEquals(48f, FitToOneLine.size(48f, 840f, 840f, 0.75f), DELTA);
    }

    @Test
    public void shrinksInProportionWhenTextIsWider() {
        // Greek on a Nokia 6: 294 dp of text, 280 dp of space.
        assertEquals(48f * 280f / 294f, FitToOneLine.size(48f, 294f, 280f, 0.75f), DELTA);
    }

    @Test
    public void usesTheSmallestSizeWhenItJustFits() {
        assertEquals(36f, FitToOneLine.size(48f, 400f, 300f, 0.75f), DELTA);
    }

    @Test
    public void keepsNormalSizeWhenEvenTheSmallestSizeIsTooWide() {
        // Greek at font size 130 %: 382 dp of text, 280 dp of space. The text goes to two lines.
        assertEquals(48f, FitToOneLine.size(48f, 382f, 280f, 0.75f), DELTA);
    }

    @Test
    public void keepsNormalSizeBeforeTheViewHasAWidth() {
        assertEquals(48f, FitToOneLine.size(48f, 600f, 0f, 0.75f), DELTA);
        assertEquals(48f, FitToOneLine.size(48f, 600f, -4f, 0.75f), DELTA);
    }
}
