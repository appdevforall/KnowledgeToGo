/*
 * ============================================================================
 * Name        : DiskGuardReporter.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-386 (Layer 3). Sends one disk-guard event to GlitchTip
 *               through Sentry, with its level, tags and extras. The caller
 *               checks the user's consent first. See ADR-386 section 7.
 * ============================================================================
 */
package org.appdevforall.k2go.diskguard.data;

import io.sentry.Sentry;
import io.sentry.SentryLevel;

/** The Sentry side of the disk-guard report. No Android dependency, so a JVM test can run it. */
public final class DiskGuardReporter {

    private DiskGuardReporter() {}

    /**
     * Captures {@code "K2GO-386 disk-guard <action>"} at WARNING level. The fields go on the scope of
     * this capture: on Android, Sentry runs in global hub mode, and there a static capture inside
     * {@code Sentry.withScope} does not use that scope, so the event lost its level, tags and extras.
     */
    public static void report(String source, String action, long floorBytes, boolean reaped,
                              long reclaimedBytes, int tripOrStreak, String firehosePaths) {
        Sentry.captureMessage("K2GO-386 disk-guard " + action, scope -> {
            scope.setLevel(SentryLevel.WARNING);
            scope.setTag("event", "disk_guard");
            scope.setTag("action", action);
            scope.setTag("source", source);
            scope.setTag("reaped", String.valueOf(reaped));
            scope.setExtra("floor_bytes", String.valueOf(floorBytes));
            scope.setExtra("reclaimed_bytes", String.valueOf(reclaimedBytes));
            scope.setExtra("trip_or_streak", String.valueOf(tripOrStreak));
            scope.setExtra("firehose_paths", firehosePaths);
        });
    }
}
