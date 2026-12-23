/*
 * ============================================================================
 * Name        : RepoOffer.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-671. What the app offers for the Forgejo example repos, from
 *               the box answer. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.forgejo.domain;

public enum RepoOffer {
    /** K2Go can sign in (or can create the admin) and there are no example repos. */
    INSTALL,
    /** K2Go can sign in and the example repos are present. */
    UPDATE,
    /** An admin exists and Forgejo refused the password that K2Go has. */
    BLOCKED,
    /** Forgejo did not answer. This says nothing about the password. */
    NO_ANSWER,
    /** The box is too old to answer the question: offer nothing. */
    NOT_SUPPORTED;

    public static RepoOffer of(boolean reachable, boolean manageable, int repoCount) {
        if (!reachable) return NO_ANSWER;
        if (!manageable) return BLOCKED;
        return repoCount > 0 ? UPDATE : INSTALL;
    }
}
