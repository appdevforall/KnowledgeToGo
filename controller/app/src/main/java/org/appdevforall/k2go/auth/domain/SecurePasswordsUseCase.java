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

import org.appdevforall.k2go.dependency.domain.DashNodeRequirement;
import org.appdevforall.k2go.dependency.domain.DashNodeVersion;

import java.util.ArrayList;
import java.util.List;

public final class SecurePasswordsUseCase {
    private SecurePasswordsUseCase() {}

    public enum Step { RANDOMIZE, UPDATE_FIRST }

    /** The minimum dash-node for random passwords, {major, minor, patch}. */
    public static int[] minimum() { return DashNodeRequirement.minFor(DashNodeRequirement.RANDOM_PASSWORDS); }

    /** UPDATE_FIRST only when the version is known and below the minimum. A version that cannot be read
     *  gives RANDOMIZE: the box answers for itself, and the outcome tells the truth. An update on a
     *  guess could stop the box. */
    public static Step next(String installed, int[] min) {
        if (!DashNodeVersion.isReadable(installed)) return Step.RANDOMIZE;
        return DashNodeVersion.atLeast(installed, min) ? Step.RANDOMIZE : Step.UPDATE_FIRST;
    }

    /** The services whose factory password can still work although nobody tried to change it: the box
     *  answered, but the service did not (it is still starting), or the default is not known. Not here: a
     *  service with no admin account (no password to protect), and a service that rejects the stored
     *  password (AuthNotice has its own notice for that). */
    public static List<String> notKnownSafe(List<PasswordState> states) {
        List<String> out = new ArrayList<>();
        for (PasswordState s : states) {
            if (s.sync == PasswordState.Sync.UNREACHABLE
                    || (s.sync == PasswordState.Sync.OK && s.factoryDefault == null)) out.add(s.service);
        }
        return out;
    }
}
