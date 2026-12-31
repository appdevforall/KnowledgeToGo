/*
 * ============================================================================
 * Name        : DashNodeFirst.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-682. The one rule for "does this action need a dash-node update first?". An action
 *               declares the minimum dash-node that it needs (DashNodeRequirement). The app updates
 *               dash-node first only when the installed version is known and below that minimum: a known
 *               dependency, not an update for its own sake. Pure JVM, unit-tested.
 * ============================================================================
 */
package org.appdevforall.k2go.dependency.domain;

public final class DashNodeFirst {
    private DashNodeFirst() {}

    public enum Step { START, UPDATE_FIRST }

    /** What the action does after a dash-node update that it waited for. */
    public enum After { START, NOT_UPDATED, STILL_BELOW }

    /** UPDATE_FIRST only when there is a minimum and the installed version is known and below it. A
     *  version that cannot be read gives START: the box answers for itself, and an update on a guess can
     *  stop the box. */
    public static Step next(String installed, int[] min) {
        if (min == null || !DashNodeVersion.isReadable(installed)) return Step.START;
        return DashNodeVersion.atLeast(installed, min) ? Step.START : Step.UPDATE_FIRST;
    }

    /** After the update ended: START when it finished and the box now meets the minimum, NOT_UPDATED when
     *  it failed or was cancelled, STILL_BELOW when it finished but the version is still too old (for
     *  example, the update had nothing newer to install). */
    public static After afterUpdate(boolean finished, String installed, int[] min) {
        if (!finished) return After.NOT_UPDATED;
        return next(installed, min) == Step.START ? After.START : After.STILL_BELOW;
    }
}
