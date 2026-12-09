package org.appdevforall.k2go.screensaver.domain;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class IdlePolicyTest {

    private static final long MIN = 60L * 1000L;

    @Test
    public void noStoredTimeUsesFifteenMinutes() {
        assertEquals(15L * MIN, IdlePolicy.effectiveTimeoutMs(0L));
        assertEquals(IdlePolicy.DEFAULT_TIMEOUT_MS, IdlePolicy.effectiveTimeoutMs(-5L));
    }

    @Test
    public void aTooShortStoredTimeUsesTheDefault() {
        assertEquals(IdlePolicy.DEFAULT_TIMEOUT_MS, IdlePolicy.effectiveTimeoutMs(IdlePolicy.MIN_TIMEOUT_MS - 1));
    }

    @Test
    public void aValidStoredTimeIsKept() {
        assertEquals(IdlePolicy.MIN_TIMEOUT_MS, IdlePolicy.effectiveTimeoutMs(IdlePolicy.MIN_TIMEOUT_MS));
        assertEquals(5L * 60L * 1000L, IdlePolicy.effectiveTimeoutMs(5L * 60L * 1000L));
    }

    @Test
    public void waitIsTheRestOfTheIdleTime() {
        assertEquals(700L, IdlePolicy.msUntilDue(1_300L, 1_000L, 1_000L));
    }

    @Test
    public void dueWhenTheIdleTimeIsOver() {
        assertEquals(0L, IdlePolicy.msUntilDue(2_000L, 1_000L, 1_000L));
        assertEquals(0L, IdlePolicy.msUntilDue(9_000L, 1_000L, 1_000L));
    }

    @Test
    public void anInputInTheFutureDoesNotGiveALongerWait() {
        assertEquals(1_000L, IdlePolicy.msUntilDue(1_000L, 1_500L, 1_000L));
    }

    @Test
    public void showsOnlyWhenOnAndInFrontAndNotBlocked() {
        assertEquals(IdlePolicy.Decision.SHOW, IdlePolicy.decide(true, true, false));
    }

    @Test
    public void aBusyScreenRestartsTheTimer() {
        assertEquals(IdlePolicy.Decision.RESTART_TIMER, IdlePolicy.decide(true, true, true));
    }

    @Test
    public void offOrInTheBackgroundWaitsForTheNextScreen() {
        assertEquals(IdlePolicy.Decision.WAIT_FOR_NEXT_SCREEN, IdlePolicy.decide(false, true, false));
        assertEquals(IdlePolicy.Decision.WAIT_FOR_NEXT_SCREEN, IdlePolicy.decide(true, false, false));
        assertEquals(IdlePolicy.Decision.WAIT_FOR_NEXT_SCREEN, IdlePolicy.decide(false, false, true));
    }

    @Test
    public void theChoiceIsTheStoredTimeInSteps() {
        assertEquals(15, IdlePolicy.choiceMinutes(0L));
        assertEquals(30, IdlePolicy.choiceMinutes(30L * MIN));
        assertEquals(60, IdlePolicy.choiceMinutes(60L * MIN));
    }

    @Test
    public void aStoredTimeOffTheStepsShowsTheNearestChoice() {
        assertEquals(15, IdlePolicy.choiceMinutes(15_000L));      // a short test time
        assertEquals(45, IdlePolicy.choiceMinutes(40L * MIN));
        assertEquals(60, IdlePolicy.choiceMinutes(3L * 60L * MIN));
    }

    @Test
    public void aChoiceStoresItsMinutesInsideTheRange() {
        assertEquals(45L * MIN, IdlePolicy.timeoutMsForChoice(45));
        assertEquals(15L * MIN, IdlePolicy.timeoutMsForChoice(0));
        assertEquals(15L * MIN, IdlePolicy.timeoutMsForChoice(20));
        assertEquals(60L * MIN, IdlePolicy.timeoutMsForChoice(90));
    }
}
