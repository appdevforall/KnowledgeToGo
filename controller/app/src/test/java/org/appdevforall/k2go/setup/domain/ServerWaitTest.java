package org.appdevforall.k2go.setup.domain;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** K2GO-647: a run asks for the server one time, and each wait is timed from its own start. */
public class ServerWaitTest {

    private static final long TIMEOUT = 45_000L;

    @Test
    public void aServerThatStaysAwayIsSlowAfterTheTimeout() {
        ServerWait w = new ServerWait();
        assertTrue(w.begin(1_000L));
        assertFalse(w.isSlow(46_000L, TIMEOUT));
        assertTrue(w.isSlow(46_001L, TIMEOUT));
    }

    @Test
    public void aLaterStopIsTimedFromTheLastMomentUp() {
        ServerWait w = new ServerWait();
        w.begin(1_000L);
        w.serverUp(600_000L);
        assertFalse(w.isSlow(603_000L, TIMEOUT));
        assertTrue(w.isSlow(645_001L, TIMEOUT));
    }

    @Test
    public void aLaterStopDoesNotAskForTheServerAgain() {
        // The disk guard can stop the server on purpose while content downloads after the run.
        ServerWait w = new ServerWait();
        w.begin(1_000L);
        w.serverUp(20_000L);
        assertFalse(w.begin(30_000L));
    }

    @Test
    public void aRetryAsksAgainAndStartsAFreshWait() {
        ServerWait w = new ServerWait();
        w.begin(1_000L);
        w.reset();
        assertFalse(w.isSlow(900_000L, TIMEOUT));
        assertTrue(w.begin(900_000L));
        assertFalse(w.isSlow(901_000L, TIMEOUT));
    }
}
