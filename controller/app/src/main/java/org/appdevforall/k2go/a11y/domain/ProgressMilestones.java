/*
 * ============================================================================
 * Name        : ProgressMilestones.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-690. When the progress of one job is worth speaking.
 * ============================================================================
 */
package org.appdevforall.k2go.a11y.domain;

/**
 * The one rule for spoken progress. A job speaks when its state changes and when it passes 25, 50
 * or 75 percent, not at each percent. 100 percent is silent: the end state follows it.
 */
public final class ProgressMilestones {

    /** What to speak for one update. */
    public enum Say { NOTHING, STATE, PERCENT }

    static final int STEP = 25;
    /** A fast job passes its milestones faster than a voice can read them. */
    static final long MIN_GAP_MS = 5_000L;

    private String state;
    private int milestone;
    private long spokenAt;

    /**
     * @param state   the state in words; a change of it is a change of the job
     * @param percent 0 to 100, or below 0 when not known
     * @param atRest  the job does not move (queued, ended). At rest it speaks no percent, and it is
     *                silent the first time it is seen: that is not news.
     */
    public Say next(String state, int percent, boolean atRest, long nowMs) {
        int reached = percent <= 0 ? 0 : Math.min(percent, 99) / STEP * STEP;
        if (!state.equals(this.state)) {
            boolean news = this.state != null || !atRest;
            this.state = state;
            milestone = reached;   // also down: a second pass counts from zero again
            spokenAt = nowMs;
            return news ? Say.STATE : Say.NOTHING;
        }
        if (atRest || reached <= milestone) return Say.NOTHING;
        milestone = reached;
        if (nowMs - spokenAt < MIN_GAP_MS) return Say.NOTHING;
        spokenAt = nowMs;
        return Say.PERCENT;
    }
}
