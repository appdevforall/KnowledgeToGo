/*
 * ============================================================================
 * Name        : SecureOutcome.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-658. The result of setting random passwords: which services CONFIRMED the new password and
 *               which did not (failed, answered unverified, or never asked). A call that ended is not a
 *               call that succeeded. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class SecureOutcome {
    public final List<String> confirmed;
    public final List<String> notConfirmed;

    public SecureOutcome(List<String> confirmed, List<String> notConfirmed) {
        this.confirmed = Collections.unmodifiableList(new ArrayList<>(confirmed));
        this.notConfirmed = Collections.unmodifiableList(new ArrayList<>(notConfirmed));
    }

    /** True only when at least one service confirmed and none is left unconfirmed. An empty outcome is not a success. */
    public boolean allConfirmed() { return !confirmed.isEmpty() && notConfirmed.isEmpty(); }

    /** The same outcome with more services that were never asked (their status did not answer). */
    public SecureOutcome withUnasked(List<String> unasked) {
        List<String> more = new ArrayList<>(notConfirmed);
        more.addAll(unasked);
        return new SecureOutcome(confirmed, more);
    }
}
