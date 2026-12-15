package org.appdevforall.k2go.networkpolicy.presentation;

import android.content.Context;

import androidx.annotation.NonNull;

import org.appdevforall.k2go.networkpolicy.domain.MeteredLink;

/**
 * DEBUG-ONLY. K2GO-590: posts the metered network notice for a given link, for
 * {@link org.appdevforall.k2go.notifications.debug.DebugNotifShowcaseReceiver}. It is in the
 * observer package because the notice method is package-private. It does not change the network
 * state or the data consent.
 */
public final class MeteredNoticeShowcase {

    private MeteredNoticeShowcase() {}

    public static void post(@NonNull Context ctx, @NonNull MeteredLink link) {
        MeteredNetworkObserver.notifyMetered(ctx, link);
    }
}
