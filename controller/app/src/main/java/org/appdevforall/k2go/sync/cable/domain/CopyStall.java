/*
 * ============================================================================
 * Name        : CopyStall.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The stall rule of a Clone receive (K2GO-481). A copy whose
 *               byte count does not go up for LIMIT_MS stops with a cause.
 *               The rsync --timeout does not stop a receiver whose sender
 *               went silent with the link up (a frozen or sleeping phone),
 *               and a path that fails again and again moves no byte. Only
 *               a new highest count resets the time: a chunk that goes back
 *               to the queue takes its bytes away, and that is no progress.
 *               Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.cable.domain;

public final class CopyStall {

    /** No progress for this long stops the copy. A draft value (decision D4 of K2GO-481). */
    public static final long LIMIT_MS = 120_000;

    private final long limitMs;
    private long best = Long.MIN_VALUE;
    private long since;

    public CopyStall(long limitMs) {
        this.limitMs = limitMs;
    }

    /**
     * Feeds the bytes copied so far, about once a second. True when the count did not go above
     * its highest value for the limit.
     */
    public boolean stalled(long nowMs, long bytesDone) {
        if (bytesDone > best) {
            best = bytesDone;
            since = nowMs;
            return false;
        }
        return nowMs - since >= limitMs;
    }
}
