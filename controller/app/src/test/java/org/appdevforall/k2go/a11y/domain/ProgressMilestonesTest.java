/*
 * ============================================================================
 * Name        : ProgressMilestonesTest.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-690. Tests for the rule of the spoken progress.
 * ============================================================================
 */
package org.appdevforall.k2go.a11y.domain;

import static org.junit.Assert.assertEquals;

import org.appdevforall.k2go.a11y.domain.ProgressMilestones.Say;
import org.junit.Test;

public class ProgressMilestonesTest {

    private final ProgressMilestones m = new ProgressMilestones();
    private long now = 1_000_000L;

    private Say run(String state, int percent) {
        now += 60_000L;
        return m.next(state, percent, false, now);
    }

    private Say rest(String state) {
        now += 60_000L;
        return m.next(state, -1, true, now);
    }

    @Test
    public void aRunningJobSpeaksItsStateOneTime() {
        assertEquals(Say.STATE, run("Installing", -1));
        assertEquals(Say.NOTHING, run("Installing", -1));
        assertEquals(Say.NOTHING, run("Installing", 0));
        assertEquals(Say.NOTHING, run("Installing", 24));
    }

    @Test
    public void eachMilestoneSpeaksOneTimeAndTheEndIsTheState() {
        run("Installing", 0);
        assertEquals(Say.PERCENT, run("Installing", 26));
        assertEquals(Say.NOTHING, run("Installing", 49));
        assertEquals(Say.PERCENT, run("Installing", 50));
        assertEquals(Say.PERCENT, run("Installing", 80));
        assertEquals(Say.NOTHING, run("Installing", 100));
        assertEquals(Say.STATE, rest("Installed"));
        assertEquals(Say.NOTHING, rest("Installed"));
    }

    @Test
    public void aScreenThatOpensInTheMiddleDoesNotRepeatThePassedMilestones() {
        assertEquals(Say.STATE, run("Installing", 60));
        assertEquals(Say.NOTHING, run("Installing", 70));
        assertEquals(Say.PERCENT, run("Installing", 75));
    }

    @Test
    public void aDipDoesNotSpeakTheSameMilestoneAgain() {
        run("Downloading", 0);
        assertEquals(Say.PERCENT, run("Downloading", 50));
        assertEquals(Say.NOTHING, run("Downloading", 10));
        assertEquals(Say.NOTHING, run("Downloading", 55));
        assertEquals(Say.NOTHING, run("Downloading", -1));
        assertEquals(Say.PERCENT, run("Downloading", 75));
    }

    @Test
    public void pauseResumeAndANewPassAreNews() {
        run("Downloading", 60);
        assertEquals(Say.STATE, rest("Paused"));
        assertEquals(Say.STATE, run("Downloading", 60));
        assertEquals(Say.STATE, run("Checking", 0));
        assertEquals(Say.PERCENT, run("Checking", 25));
    }

    @Test
    public void aJobAtRestIsSilentWhenItIsFirstSeen() {
        assertEquals(Say.NOTHING, rest("Queued"));
        assertEquals(Say.STATE, run("Installing", 0));
    }

    @Test
    public void aFastJobDoesNotPileUpSpeech() {
        assertEquals(Say.STATE, m.next("Copying", 0, false, now));
        assertEquals(Say.NOTHING, m.next("Copying", 30, false, now + 1_000));
        assertEquals(Say.PERCENT, m.next("Copying", 55, false, now + 5_000));
        assertEquals(Say.NOTHING, m.next("Copying", 80, false, now + 6_000));
        assertEquals(Say.STATE, m.next("Done", -1, true, now + 7_000));
    }
}
