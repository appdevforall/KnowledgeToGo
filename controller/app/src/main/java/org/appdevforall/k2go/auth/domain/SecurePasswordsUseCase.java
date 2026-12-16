/*
 * ============================================================================
 * Name        : SecurePasswordsUseCase.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-658. Can this box set a random password now? One rule, read from the INSTALLED dash-node
 *               version (the route exists from 1.6.9 with a verified answer). Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.domain;

import androidx.annotation.Nullable;

import org.appdevforall.k2go.dependency.domain.DashNodeRequirement;
import org.appdevforall.k2go.dependency.domain.DashNodeVersion;

public final class SecurePasswordsUseCase {
    private SecurePasswordsUseCase() {}

    public enum Step { RANDOMIZE, UPDATE_FIRST }

    /** The minimum dash-node for random passwords, {major, minor, patch}. */
    public static int[] minimum() { return DashNodeRequirement.minFor(DashNodeRequirement.RANDOM_PASSWORDS); }

    /** UPDATE_FIRST only when the version is known and below the minimum. A version that cannot be read
     *  gives RANDOMIZE: the box answers for itself, and the outcome tells the truth. An update on a
     *  guess could stop the box. */
    public static Step next(@Nullable String installed, int[] min) {
        if (!DashNodeVersion.isReadable(installed)) return Step.RANDOMIZE;
        return DashNodeVersion.atLeast(installed, min) ? Step.RANDOMIZE : Step.UPDATE_FIRST;
    }
}
