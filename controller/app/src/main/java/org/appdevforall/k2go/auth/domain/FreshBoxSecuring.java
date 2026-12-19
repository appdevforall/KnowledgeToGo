/*
 * ============================================================================
 * Name        : FreshBoxSecuring.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-671. The rules of the job that sets random passwords on a fresh box with no
 *               screen: when a service may be asked, what its status means, and how long the job
 *               asks the box itself. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.domain;

import org.appdevforall.k2go.system.domain.PlatformPresence;

public final class FreshBoxSecuring {
    private FreshBoxSecuring() {}

    /** What the Home probe answer of this box run says about a service. */
    public enum Answer { WAIT, ASK, DROP }

    /** What to do after the status of a service. NOT_NOW: try again later in this box run
     *  ({@link #retryDelayMs}), then at the next box start. */
    public enum Step { RANDOMIZE, CONFIRMED, SAFE, MISMATCH, NO_ACCOUNT, NOT_NOW }

    /** The first probe of the job after the box is up; each next one waits twice as long. */
    public static final long FIRST_PROBE_MS = 30_000L;

    /** Probes at 30, 90, 210, 450 and 930 s after the box is up. The slowest measured stable box is
     *  327 s (Galaxy S7, k2go field-data 13.8), and Kolibri with Calibre-Web took about 5 min on a
     *  Nokia 6: the last probe leaves a margin of about 2.8 times. After it, the job waits for a Home
     *  probe or the next box start, and sends no more requests to a busy phone (ENG-10). */
    public static final int MAX_PROBES = 5;

    /** A service that is not ready for a sign-in (dash-node 503, or no answer) gets more tries in the
     *  same box run, 60, 120 and 240 s after the one before. An unattended phone can run for days with
     *  no new box start, so the next start is too late; on a busy phone the waits grow (ENG-10). */
    public static final long FIRST_RETRY_MS = 60_000L;
    public static final int MAX_RETRIES = 3;

    /** A service whose change did not confirm in this many box starts leaves the job: the reminder
     *  of the next start shows it, and the user decides. */
    public static final int MAX_FAILED_STARTS = 3;

    /** PRESENT: the service answers, so a sign-in can work. ABSENT (404): not installed. NONE or no
     *  answer in this box run: not yet. A timeout is never a failure here. */
    public static Answer onEvidence(PlatformPresence.Evidence ev) {
        if (ev == PlatformPresence.Evidence.PRESENT) return Answer.ASK;
        if (ev == PlatformPresence.Evidence.ABSENT) return Answer.DROP;
        return Answer.WAIT;
    }

    /** The wait before probe number {@code done} (0 = the first, measured from the box start), or -1
     *  when the job sends no more probes in this box run. */
    public static long probeDelayMs(int done) {
        if (done < 0 || done >= MAX_PROBES) return -1L;
        return FIRST_PROBE_MS << done;
    }

    /** The wait before retry number {@code done} (0 = the first) of a service that was not ready,
     *  or -1 when it has no more tries in this box run. */
    public static long retryDelayMs(int done) {
        if (done < 0 || done >= MAX_RETRIES) return -1L;
        return FIRST_RETRY_MS << done;
    }

    /** The sign-ins start when every service has an answer of this box run, or when the probes are
     *  over: a sign-in is a password hash in Python, so it waits for the end of the start. */
    public static boolean maySignIn(boolean allAnswered, int probesDone) {
        return allAnswered || probesDone >= MAX_PROBES;
    }

    /** A null state (the status call failed) is NOT_NOW. A change of an earlier run that the process
     *  did not see to its end shows as "generated, not factory": that is a confirmed change. */
    public static Step onStatus(PasswordState s) {
        if (s == null) return Step.NOT_NOW;
        switch (s.sync) {
            case MISMATCH:   return Step.MISMATCH;
            case NO_ACCOUNT: return Step.NO_ACCOUNT;
            case OK:
                if (s.factoryDefault == null) return Step.NOT_NOW;
                if (s.factoryDefault) return Step.RANDOMIZE;
                return s.generated ? Step.CONFIRMED : Step.SAFE;
            default:         return Step.NOT_NOW;
        }
    }
}
