/*
 * ============================================================================
 * Name        : IdlePolicy.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. When the screensaver is due: the app is in front, nobody touched it for
 *               the idle time, and the screen in front does not block it.
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.domain;

/** Rules for when the screensaver shows. Times are in milliseconds of one monotonic clock. */
public final class IdlePolicy {

    /** The idle time choices in Settings, in minutes: from 15 to 60 in steps of 15. */
    public static final int MIN_CHOICE_MIN = 15;
    public static final int MAX_CHOICE_MIN = 60;
    public static final int STEP_MIN = 15;

    /** With no stored choice, the screensaver comes after 15 minutes with no input. */
    public static final long DEFAULT_TIMEOUT_MS = minutesToMs(MIN_CHOICE_MIN);

    /**
     * A shorter stored time than this is a mistake, not a choice: use the default. Settings only
     * stores the choices above; a test on a debug build can store a shorter time with run-as.
     */
    static final long MIN_TIMEOUT_MS = 10L * 1000L;

    private IdlePolicy() {}

    public static long effectiveTimeoutMs(long storedMs) {
        return storedMs >= MIN_TIMEOUT_MS ? storedMs : DEFAULT_TIMEOUT_MS;
    }

    /** The Settings choice, in minutes, nearest to the stored idle time. */
    public static int choiceMinutes(long storedMs) {
        long minutes = Math.round(effectiveTimeoutMs(storedMs) / 60000.0);
        long steps = Math.round((double) minutes / STEP_MIN);
        return (int) Math.max(MIN_CHOICE_MIN, Math.min(MAX_CHOICE_MIN, steps * STEP_MIN));
    }

    /** The idle time to store for a Settings choice; a value off the steps goes to the nearest one. */
    public static long timeoutMsForChoice(int minutes) {
        return minutesToMs(choiceMinutes(minutesToMs(Math.max(minutes, MIN_CHOICE_MIN))));
    }

    private static long minutesToMs(long minutes) {
        return minutes * 60L * 1000L;
    }

    /** Milliseconds until the screensaver is due; 0 when it is due now. */
    public static long msUntilDue(long nowMs, long lastInputMs, long timeoutMs) {
        long idle = nowMs - lastInputMs;
        return idle >= timeoutMs ? 0L : timeoutMs - Math.max(0L, idle);
    }

    /**
     * What to do when the idle time is over.
     *
     * @param appInFront a screen of this app is in front (the screensaver never shows over another app)
     * @param blocked    the screen in front blocks the screensaver (for example a full-screen video)
     */
    public static Decision decide(boolean enabled, boolean appInFront, boolean blocked) {
        if (!enabled || !appInFront) return Decision.WAIT_FOR_NEXT_SCREEN;
        if (blocked) return Decision.RESTART_TIMER;
        return Decision.SHOW;
    }

    public enum Decision {
        /** Show the screensaver now. */
        SHOW,
        /** Count the idle time again from now (the screen in front is busy). */
        RESTART_TIMER,
        /** Do nothing; the timer starts again when a screen of the app comes to the front. */
        WAIT_FOR_NEXT_SCREEN
    }
}
