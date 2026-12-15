/*
 * ============================================================================
 * Name        : PasswordStateTest.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-649. The reveal rule: the app may show the stored password only when the box
 *               generated it and the stored copy signs in now (in sync).
 * ============================================================================
 */
package org.appdevforall.k2go.auth.domain;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PasswordStateTest {

    private static PasswordState state(PasswordState.Sync sync, boolean generated) {
        return new PasswordState("kolibri", sync, false, 6, true, generated);
    }

    @Test
    public void revealableOnlyWhenGeneratedAndInSync() {
        assertEquals(true, state(PasswordState.Sync.OK, true).revealable());
        assertEquals(false, state(PasswordState.Sync.OK, false).revealable());          // user-typed
        assertEquals(false, state(PasswordState.Sync.MISMATCH, true).revealable());     // out of sync
        assertEquals(false, state(PasswordState.Sync.UNREACHABLE, true).revealable());
        assertEquals(false, state(PasswordState.Sync.NO_ACCOUNT, true).revealable());
    }

    @Test
    public void generatedDefaultsFalseOnTheOlderConstructors() {
        assertEquals(false, new PasswordState("kolibri", PasswordState.Sync.OK, false).generated);
        assertEquals(false, new PasswordState("kolibri", PasswordState.Sync.OK, false, 6, true).generated);
    }
}
