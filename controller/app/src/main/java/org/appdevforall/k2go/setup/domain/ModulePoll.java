/*
 * ============================================================================
 * Name        : ModulePoll.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-647. When the install index keeps its poll loop alive during a module run.
 *               Pure JVM rule, unit-tested.
 *
 *               Nothing else redraws the index when the server comes back after a module run: the
 *               queue posts nothing after DONE. So the loop must not stop while the queue runs, even
 *               if the server is up at that moment (a run downloads before it stops the server).
 * ============================================================================
 */
package org.appdevforall.k2go.setup.domain;

public final class ModulePoll {

    private ModulePoll() {
    }

    /**
     * @param queueRunning      the module queue runs now
     * @param serverUp          the server is observed up
     * @param seedActive        a Forgejo seed is pending or running (it starts after server-up)
     * @param waitingForNetwork a proot stage is held for the network
     * @return true to poll again
     */
    public static boolean keepPolling(boolean queueRunning, boolean serverUp,
                                     boolean seedActive, boolean waitingForNetwork) {
        return queueRunning || !serverUp || seedActive || waitingForNetwork;
    }
}
