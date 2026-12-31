package org.appdevforall.k2go.dependency.domain;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** K2GO-682: dash-node first only for a known dependency. */
public class DashNodeFirstTest {

    private static final int[] MIN = {1, 6, 10};

    @Test
    public void belowTheMinimumUpdatesFirst() {
        assertEquals(DashNodeFirst.Step.UPDATE_FIRST, DashNodeFirst.next("1.6.9", MIN));
        assertEquals(DashNodeFirst.Step.UPDATE_FIRST, DashNodeFirst.next("1.3.12", MIN));
    }

    @Test
    public void atOrAboveTheMinimumStartsAtOnce() {
        assertEquals(DashNodeFirst.Step.START, DashNodeFirst.next("1.6.10", MIN));
        assertEquals(DashNodeFirst.Step.START, DashNodeFirst.next("1.7.1", MIN));
        assertEquals(DashNodeFirst.Step.START, DashNodeFirst.next("1.6.10-beta", MIN));
    }

    @Test
    public void noMinimumNeverUpdates() {
        assertEquals(DashNodeFirst.Step.START, DashNodeFirst.next("1.0.0", null));
    }

    @Test
    public void anUnreadableVersionStartsAtOnce() {
        assertEquals(DashNodeFirst.Step.START, DashNodeFirst.next(null, MIN));
        assertEquals(DashNodeFirst.Step.START, DashNodeFirst.next("", MIN));
        assertEquals(DashNodeFirst.Step.START, DashNodeFirst.next("junk", MIN));
    }

    @Test
    public void afterAFinishedUpdateThatReachedTheMinimumTheActionStarts() {
        assertEquals(DashNodeFirst.After.START, DashNodeFirst.afterUpdate(true, "1.7.1", MIN));
    }

    @Test
    public void afterAFailedOrCancelledUpdateTheActionDoesNotStart() {
        assertEquals(DashNodeFirst.After.NOT_UPDATED, DashNodeFirst.afterUpdate(false, "1.7.1", MIN));
        assertEquals(DashNodeFirst.After.NOT_UPDATED, DashNodeFirst.afterUpdate(false, null, MIN));
    }

    @Test
    public void aFinishedUpdateThatIsStillBelowSaysSo() {
        assertEquals(DashNodeFirst.After.STILL_BELOW, DashNodeFirst.afterUpdate(true, "1.6.9", MIN));
    }

    @Test
    public void aFinishedUpdateWithAnUnreadableVersionStarts() {
        assertEquals(DashNodeFirst.After.START, DashNodeFirst.afterUpdate(true, null, MIN));
    }
}
