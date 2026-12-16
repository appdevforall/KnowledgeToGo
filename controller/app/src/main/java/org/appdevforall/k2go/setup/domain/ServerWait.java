/*
 * ============================================================================
 * Name        : ServerWait.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-647. The wait for the server after a module run. Pure JVM rule, unit-tested.
 *
 *               A run asks for the server one time. The wait is timed again from the last moment the
 *               server was up, so a later short stop is not slow at once. A later stop does not ask
 *               again: the disk guard or the user can have stopped the server on purpose.
 * ============================================================================
 */
package org.appdevforall.k2go.setup.domain;

public final class ServerWait {

    private boolean asked = false;
    private long since = 0L;

    /** The run ended. Returns true the first time in the run: the caller then asks for the server. */
    public boolean begin(long now) {
        if (asked) return false;
        asked = true;
        since = now;
        return true;
    }

    /** The server is up now: a wait that starts later is timed from here. */
    public void serverUp(long now) {
        since = now;
    }

    /** A new run started. */
    public void reset() {
        asked = false;
    }

    /** True when the server stayed away longer than {@code timeoutMs}. */
    public boolean isSlow(long now, long timeoutMs) {
        return asked && now - since > timeoutMs;
    }
}
