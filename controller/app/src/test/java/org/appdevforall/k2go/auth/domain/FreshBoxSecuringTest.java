package org.appdevforall.k2go.auth.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.appdevforall.k2go.system.domain.PlatformPresence;
import org.junit.Test;

/** K2GO-671: when the fresh-box job may ask a service, and what its status means. */
public class FreshBoxSecuringTest {

    @Test public void aServiceThatAnswersIsAsked() {
        assertEquals(FreshBoxSecuring.Answer.ASK, FreshBoxSecuring.onEvidence(PlatformPresence.Evidence.PRESENT));
    }

    @Test public void aServiceThatIsNotInstalledLeaves() {
        assertEquals(FreshBoxSecuring.Answer.DROP, FreshBoxSecuring.onEvidence(PlatformPresence.Evidence.ABSENT));
    }

    @Test public void noAnswerOrATimeoutWaits() {
        assertEquals(FreshBoxSecuring.Answer.WAIT, FreshBoxSecuring.onEvidence(PlatformPresence.Evidence.NONE));
        assertEquals(FreshBoxSecuring.Answer.WAIT, FreshBoxSecuring.onEvidence(null));
    }

    @Test public void probesDoubleTheWaitAndStop() {
        assertEquals(30_000L, FreshBoxSecuring.probeDelayMs(0));
        assertEquals(60_000L, FreshBoxSecuring.probeDelayMs(1));
        assertEquals(480_000L, FreshBoxSecuring.probeDelayMs(4));
        assertEquals(-1L, FreshBoxSecuring.probeDelayMs(FreshBoxSecuring.MAX_PROBES));
        assertEquals(-1L, FreshBoxSecuring.probeDelayMs(-1));
    }

    @Test public void theLastProbeComesWellAfterTheSlowestMeasuredStart() {
        long total = 0;
        for (int i = 0; i < FreshBoxSecuring.MAX_PROBES; i++) total += FreshBoxSecuring.probeDelayMs(i);
        assertEquals(930_000L, total);
        assertTrue("margin over the 327 s Galaxy S7 start", total >= 2 * 327_000L);
    }

    @Test public void signInsWaitForEveryAnswerOrTheEndOfTheProbes() {
        assertFalse(FreshBoxSecuring.maySignIn(false, 0));
        assertFalse(FreshBoxSecuring.maySignIn(false, FreshBoxSecuring.MAX_PROBES - 1));
        assertTrue(FreshBoxSecuring.maySignIn(true, 0));
        assertTrue(FreshBoxSecuring.maySignIn(false, FreshBoxSecuring.MAX_PROBES));
    }

    @Test public void factoryPasswordIsChanged() {
        assertEquals(FreshBoxSecuring.Step.RANDOMIZE,
                FreshBoxSecuring.onStatus(new PasswordState("kolibri", PasswordState.Sync.OK, true)));
    }

    @Test public void aChangeThatAProcessDeathCutButThatGotThroughIsConfirmed() {
        assertEquals(FreshBoxSecuring.Step.CONFIRMED, FreshBoxSecuring.onStatus(
                new PasswordState("kolibri", PasswordState.Sync.OK, false, 0, false, true)));
    }

    @Test public void aPasswordThatTheUserSetIsLeftAlone() {
        assertEquals(FreshBoxSecuring.Step.SAFE,
                FreshBoxSecuring.onStatus(new PasswordState("kolibri", PasswordState.Sync.OK, false)));
    }

    @Test public void mismatchAndNoAccountAreNotChanged() {
        assertEquals(FreshBoxSecuring.Step.MISMATCH,
                FreshBoxSecuring.onStatus(new PasswordState("forgejo", PasswordState.Sync.MISMATCH, null)));
        assertEquals(FreshBoxSecuring.Step.NO_ACCOUNT,
                FreshBoxSecuring.onStatus(new PasswordState("forgejo", PasswordState.Sync.NO_ACCOUNT, null)));
    }

    @Test public void anUnknownStateIsTriedAgainLater() {
        assertEquals(FreshBoxSecuring.Step.NOT_NOW, FreshBoxSecuring.onStatus(null));
        assertEquals(FreshBoxSecuring.Step.NOT_NOW,
                FreshBoxSecuring.onStatus(new PasswordState("calibre", PasswordState.Sync.UNREACHABLE, null)));
        assertEquals(FreshBoxSecuring.Step.NOT_NOW,
                FreshBoxSecuring.onStatus(new PasswordState("calibre", PasswordState.Sync.OK, null)));
    }

    @Test
    public void retriesWaitLongerEachTimeAndEnd() {
        assertEquals(60_000L, FreshBoxSecuring.retryDelayMs(0));
        assertEquals(120_000L, FreshBoxSecuring.retryDelayMs(1));
        assertEquals(240_000L, FreshBoxSecuring.retryDelayMs(2));
        assertEquals(-1L, FreshBoxSecuring.retryDelayMs(FreshBoxSecuring.MAX_RETRIES));
        assertEquals(-1L, FreshBoxSecuring.retryDelayMs(-1));
    }
}
