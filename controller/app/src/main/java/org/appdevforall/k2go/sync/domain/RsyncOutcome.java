/*
 * ============================================================================
 * Name        : RsyncOutcome.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Domain mapping of rsync process exit codes to a typed result.
 *               Pure (no android.*, no I/O), so it is unit-testable on a plain
 *               JVM and clonable by an external host (Share-export, S14 step 1).
 *               Encodes the same exit-code policy previously inline in
 *               RsyncManager: 0/23/24 = ok, 10/12/20 = host dropped, else error.
 *               K2GO-481: the causes a user can act on have their own value.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.domain;

public final class RsyncOutcome {

    private RsyncOutcome() {
    }

    public enum Transfer {
        /** rsync finished (0 ok; 23 partial; 24 vanished source files). */
        COMPLETE,
        /** socket/stream drop — the peer went away (10/12/20). */
        HOST_DROPPED,
        /** process terminated by a signal — e.g. Android's phantom-process killer (SIGKILL). */
        KILLED,
        /** the daemon refused the session: wrong or old password, unknown module (5). */
        REFUSED,
        /** a read or write of a local file failed, usually a full disk (11). */
        FILE_IO,
        /** no data from the peer within the rsync timeout (30, 35). */
        TIMEOUT,
        /** any other non-zero exit. */
        ERROR
    }

    /**
     * True when the exit code indicates the process was terminated by SIGKILL (137 = 128 + 9).
     * On Android 12+ this is the signature of the phantom-process killer reaping a long-running
     * native child (the rsync transfer/daemon). ADFA-4496.
     */
    public static boolean wasKilledBySignal(int exitCode) {
        return exitCode == 137;
    }

    /** True for the exit codes treated as a successful transfer (0, 23, 24). */
    public static boolean isSuccess(int exitCode) {
        return exitCode == 0 || exitCode == 23 || exitCode == 24;
    }

    /** Classifies a (non-cancelled) transfer's exit code. */
    public static Transfer classifyTransfer(int exitCode) {
        if (isSuccess(exitCode)) return Transfer.COMPLETE;
        if (exitCode == 10 || exitCode == 12 || exitCode == 20) return Transfer.HOST_DROPPED;
        if (wasKilledBySignal(exitCode)) return Transfer.KILLED;
        if (exitCode == 5) return Transfer.REFUSED;
        if (exitCode == 11) return Transfer.FILE_IO;
        if (exitCode == 30 || exitCode == 35) return Transfer.TIMEOUT;
        return Transfer.ERROR;
    }
}
