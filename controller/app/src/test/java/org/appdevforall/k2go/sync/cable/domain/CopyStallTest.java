package org.appdevforall.k2go.sync.cable.domain;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CopyStallTest {

    @Test
    public void aGrowingCountNeverStalls() {
        CopyStall s = new CopyStall(10);
        for (long t = 0; t < 100; t++) assertFalse(s.stalled(t, t * 5));
    }

    @Test
    public void noNewBytesForTheLimitStalls() {
        CopyStall s = new CopyStall(10);
        assertFalse(s.stalled(0, 500));
        assertFalse(s.stalled(9, 500));
        assertTrue(s.stalled(10, 500));
    }

    @Test
    public void aChunkThatGoesBackToTheQueueIsNoProgress() {
        CopyStall s = new CopyStall(10);
        assertFalse(s.stalled(0, 500));
        assertFalse(s.stalled(4, 300));    // the failed chunk took its bytes away
        assertFalse(s.stalled(8, 450));    // the retry copies them again: still below the best
        assertTrue(s.stalled(10, 499));
    }

    @Test
    public void aNewBestResetsTheTime() {
        CopyStall s = new CopyStall(10);
        assertFalse(s.stalled(0, 500));
        assertFalse(s.stalled(9, 501));
        assertFalse(s.stalled(18, 501));
        assertTrue(s.stalled(19, 501));
    }

    @Test
    public void theFirstCountStartsTheTime() {
        CopyStall s = new CopyStall(10);
        assertFalse(s.stalled(1000, 0));
        assertTrue(s.stalled(1010, 0));
    }
}
