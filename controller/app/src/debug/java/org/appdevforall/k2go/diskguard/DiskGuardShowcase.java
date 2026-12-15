package org.appdevforall.k2go.diskguard;

import android.content.Context;

/**
 * DEBUG-ONLY. K2GO-590: posts the disk-guard notices without a real event, for
 * {@link org.appdevforall.k2go.notifications.debug.DebugNotifShowcaseReceiver}. It is in the
 * DiskGuard package because the notice methods are package-private. It does not stop, reap or
 * restart anything.
 */
public final class DiskGuardShowcase {

    private static final String REPORT = "Debug notification showcase: no real disk-guard event.";

    private DiskGuardShowcase() {}

    /** Posts the escalation notice, or the firehose notice when {@code firehose} is true. */
    public static void post(Context ctx, boolean firehose) {
        if (firehose) {
            DiskGuard.notifyFirehose(ctx, REPORT);
        } else {
            DiskGuard.notifyEscalated(ctx, REPORT);
        }
    }
}
