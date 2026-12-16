package org.appdevforall.k2go.auth.domain;

import static org.junit.Assert.assertEquals;

import org.appdevforall.k2go.auth.domain.SecurePasswordsUseCase.Step;
import org.junit.Test;

import java.util.Arrays;

/** K2GO-658: a box below dash-node 1.6.9 is updated first; one that cannot be read is tried. */
public class SecurePasswordsUseCaseTest {
    private static Step next(String v) { return SecurePasswordsUseCase.next(v, SecurePasswordsUseCase.minimum()); }

    @Test public void minimumIsOneSixNine() {
        assertEquals(1, SecurePasswordsUseCase.minimum()[0]);
        assertEquals(6, SecurePasswordsUseCase.minimum()[1]);
        assertEquals(9, SecurePasswordsUseCase.minimum()[2]);
    }

    @Test public void oldBoxUpdatesFirst() {
        assertEquals(Step.UPDATE_FIRST, next("1.6.8"));
        assertEquals(Step.UPDATE_FIRST, next("1.6.4"));
        assertEquals(Step.UPDATE_FIRST, next("1.6.3"));
        assertEquals(Step.UPDATE_FIRST, next("1.1.9"));
    }

    @Test public void newEnoughBoxRandomizes() {
        assertEquals(Step.RANDOMIZE, next("1.6.9"));
        assertEquals(Step.RANDOMIZE, next("1.6.10"));
        assertEquals(Step.RANDOMIZE, next("1.7.0"));
    }

    @Test public void aServiceThatIsStillStartingIsNotKnownSafe() {
        assertEquals(Arrays.asList("starting", "mismatch", "unknown"), SecurePasswordsUseCase.notKnownSafe(Arrays.asList(
                new PasswordState("factory", PasswordState.Sync.OK, true),     // this one is tried
                new PasswordState("changed", PasswordState.Sync.OK, false),
                new PasswordState("starting", PasswordState.Sync.UNREACHABLE, null),
                new PasswordState("mismatch", PasswordState.Sync.MISMATCH, null),
                new PasswordState("unknown", PasswordState.Sync.OK, null),
                new PasswordState("none", PasswordState.Sync.NO_ACCOUNT, null))));
    }

    @Test public void unreadableVersionRandomizesAndTheOutcomeTellsTheTruth() {
        assertEquals(Step.RANDOMIZE, next(null));
        assertEquals(Step.RANDOMIZE, next(""));
        assertEquals(Step.RANDOMIZE, next("not-a-version"));
    }
}
