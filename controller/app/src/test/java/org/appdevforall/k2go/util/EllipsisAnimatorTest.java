package org.appdevforall.k2go.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class EllipsisAnimatorTest {

    @Test
    public void theTextAlwaysHoldsTheThreeDots() {
        assertEquals("Please wait...", EllipsisAnimator.textOf("Please wait"));
    }

    @Test
    public void theDotsShowOneByOneAndStartAgain() {
        int base = "Wait".length();
        int[] visible = {0, 1, 2, 3, 0};
        for (int frame = 0; frame < visible.length; frame++) {
            assertEquals("frame " + frame, base + visible[frame],
                    EllipsisAnimator.hiddenFrom("Wait", frame));
        }
    }

    @Test
    public void theBaseLosesItsOwnTrailingDots() {
        assertEquals("Please wait", EllipsisAnimator.baseOf("Please wait."));
        assertEquals("Please wait", EllipsisAnimator.baseOf("Please wait\u2026 "));
        assertEquals("", EllipsisAnimator.baseOf(null));
    }
}
