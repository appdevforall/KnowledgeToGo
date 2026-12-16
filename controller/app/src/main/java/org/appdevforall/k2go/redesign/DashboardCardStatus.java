/*
 * ============================================================================
 * Name        : DashboardCardStatus.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-5339. The one place that FETCHES the Dashboard card's update state — cache-first,
 *               then a live /update-check, degrading to offline — and delivers it as a resolved
 *               DashboardCardState. Both surfaces (the detail card and the module-hub row) call this
 *               and only render; without it each would re-implement the cache/live/offline dance and
 *               they would drift. The rule that turns inputs into a state is the pure
 *               DashboardCardState (domain); this is the glue that gathers the inputs.
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.content.Context;

import org.appdevforall.k2go.dashboard.domain.DashboardCardState;

public final class DashboardCardStatus {

    private DashboardCardStatus() {}

    /** Delivered on the main thread. May be called TWICE: once immediately with the cached/offline
     *  state (so the pill isn't stuck on "Checking…"), then again with the live result. The caller
     *  guards its own view lifecycle (isAdded) before painting. */
    public interface Listener { void onState(DashboardCardState state); }

    /** K2GO-658: true when a screen that comes back must call {@link #fetch} again. */
    public static boolean isStale(Context ctx, DashboardCardState shown) {
        return shown == null || !shown.stillHolds(!org.appdevforall.k2go.delivery.data.OnlineConsent.isEnabled(ctx),
                org.appdevforall.k2go.networkpolicy.data.AndroidNetworkClassifier.hasInternet(ctx),
                org.appdevforall.k2go.networkpolicy.data.NetworkCostAdmission.allowsAutomatic(ctx));
    }

    /**
     * Resolve the card state and hand it to {@code l}. Cache and connectivity are read synchronously
     * on the calling (main) thread; the live check is async via {@link DashboardClient#updateCheck},
     * which already posts back to main.
     */
    public static void fetch(Context context, Listener l) {
        final Context ctx = context.getApplicationContext();
        final boolean online = org.appdevforall.k2go.networkpolicy.data.AndroidNetworkClassifier.hasInternet(ctx);

        // K2GO-658: Keep offline is the user's choice (OnlineConsent, read each time, never copied). The
        // app does not check for updates then, so say so; a saved result is old and is not shown as current.
        if (!org.appdevforall.k2go.delivery.data.OnlineConsent.isEnabled(ctx)) {
            l.onState(DashboardCardState.resolve(true, online, false, false, false, null, null,
                    UpdateStatusCache.has(ctx), UpdateStatusCache.updateAvailable(ctx)));
            return;
        }

        // K2GO-580: the box's check is a git fetch to GitHub that the user did not ask for: it follows
        // allowsAutomatic. Else the state below stands.
        final boolean checks = online
                && org.appdevforall.k2go.networkpolicy.data.NetworkCostAdmission.allowsAutomatic(ctx);

        // Cached-first (ADFA-5026) so the UI isn't blank while the live check runs; the cache holds
        // only the boolean, so no versions -> no arrow from a cached state.
        if (UpdateStatusCache.has(ctx)) {
            l.onState(DashboardCardState.resolve(false,
                    online, checks, false, false, null, null, true, UpdateStatusCache.updateAvailable(ctx)));
        } else {
            // Always deliver a state: the screen may still show the one from before the choice changed.
            l.onState(DashboardCardState.resolve(false, online, checks, false, false, null, null, false, false));
        }
        if (!checks) return;

        DashboardClient.updateCheck(new DashboardClient.UpdateCb() {
            @Override public void onResult(String installed, String available, boolean updateAvailable) {
                UpdateStatusCache.save(ctx, updateAvailable);
                // A check can take long: read the choice and the network again.
                l.onState(DashboardCardState.resolve(!org.appdevforall.k2go.delivery.data.OnlineConsent.isEnabled(ctx),
                        org.appdevforall.k2go.networkpolicy.data.AndroidNetworkClassifier.hasInternet(ctx), false,
                        true, updateAvailable, installed, available, true, updateAvailable));
            }
            @Override public void onErr(String message) {
                // Online but the check failed (box stopped): fall back to the cached state, or Not checked
                // when nothing is cached. Re-read connectivity in case the network just dropped.
                l.onState(DashboardCardState.resolve(!org.appdevforall.k2go.delivery.data.OnlineConsent.isEnabled(ctx),
                        org.appdevforall.k2go.networkpolicy.data.AndroidNetworkClassifier.hasInternet(ctx), false, false, false, null, null,
                        UpdateStatusCache.has(ctx), UpdateStatusCache.updateAvailable(ctx)));
            }
        });
    }
}
