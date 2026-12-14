package org.appdevforall.k2go.setup.domain;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ModulePollTest {

    @Test
    public void runningQueueKeepsPollingWhileTheServerIsStillUp() {
        // The run downloads first, so the server is up at its start: the loop must not stop there.
        assertTrue(ModulePoll.keepPolling(true, true, false, false));
    }

    @Test
    public void endedRunKeepsPollingUntilTheServerIsBack() {
        assertTrue(ModulePoll.keepPolling(false, false, false, false));
    }

    @Test
    public void endedRunWithTheServerUpStops() {
        assertFalse(ModulePoll.keepPolling(false, true, false, false));
    }

    @Test
    public void seedOrNetworkHoldKeepsPollingAfterServerUp() {
        assertTrue(ModulePoll.keepPolling(false, true, true, false));
        assertTrue(ModulePoll.keepPolling(false, true, false, true));
    }
}
