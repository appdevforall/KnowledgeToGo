/*
 * ============================================================================
 * Name        : DashboardRebuild.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-5011 / ADFA-5051 / ADFA-5333. Single entry point for starting a dash-node REST-core
 *               rebuild, shared by the Module-management hub row and the dashboard detail card. Gated
 *               flow: busy check (EnvironmentLock) -> internet check -> confirm dialog -> start.
 *
 *               ADFA-5051 — version-gated cutover: from dash-node 1.2.0 the core updates ITSELF LIVE
 *               over REST (POST /system/dashboard/rebuild: the blue-green rebuild that stages, smoke-
 *               tests, atomically swaps and rolls back on failure — no rootfs/proot). Installs still
 *               on < 1.2.0 predate that, so they take the heavier proot rebuild (InstallService) once
 *               to reach 1.2.0; from there every later update is the live REST path.
 *
 *               ADFA-5333 — the LIVE path now runs in the BACKGROUND: it hands off to
 *               DashboardRebuildService (foreground notification) instead of trapping the user behind a
 *               non-cancelable modal. Completion is the server's signal (done/error), not a time cap, so
 *               there is no "taking longer than usual" timeout; a visible card refreshes on the
 *               service's completion broadcast. The proot path (< 1.2.0) is unchanged.
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.install.presentation.InstallService;
import org.appdevforall.k2go.system.domain.Operation;
import org.appdevforall.k2go.ui.dialog.BrandDialog;
import org.appdevforall.k2go.util.AppExecutors;
import org.appdevforall.k2go.util.Snackbars;

public final class DashboardRebuild {
    private DashboardRebuild() {}

    /** Gate then confirm then start. {@code anchor} is where the "busy"/"no internet"/"started"
     *  snackbars show. A visible dashboard card refreshes itself on
     *  {@link DashboardRebuildService#ACTION_STATE} (ADFA-5333), so there is no completion callback to
     *  pass here — the background update outlives this fragment. */
    public static void confirmAndStart(@NonNull Fragment host, @NonNull View anchor, boolean updateAvailable) {
        Context ctx = host.requireContext();
        if (org.appdevforall.k2go.env.EnvironmentLock.isHeld(ctx)) {
            Snackbars.make(anchor, org.appdevforall.k2go.util.BusyMessage.resFor(ctx)).show();
            return;
        }
        if (!org.appdevforall.k2go.networkpolicy.data.AndroidNetworkClassifier.hasInternet(ctx)) {
            Snackbars.make(anchor, R.string.k2go_dash_needs_internet).show();
            return;
        }
        // ADFA-5339: a versionless "Update the Website" checkbox (default on) rides on the confirm. It
        // refreshes the served landing page in the same run — a SEPARATE, unversioned artifact, so it
        // carries no version label.
        // ADFA-5339: the confirm matches the primary action — "Update" when a newer build exists,
        // "Rebuild" for a manual re-apply — so the dialog can't say "Rebuild" over an "Update" button.
        new BrandDialog(ctx)
                .setTitle(updateAvailable ? R.string.k2go_dash_update_confirm_title
                                          : R.string.k2go_dash_rebuild_confirm_title)
                .setMessage(R.string.k2go_dash_rebuild_confirm_msg)
                .setCheckbox(R.string.k2go_dash_update_site, true)
                // K2GO-557: after the user confirms, a low-memory device gets one more in-app advisory
                // ("Not now / Start anyway") before the update actually starts. Fine memory proceeds at once.
                .setPositive(updateAvailable ? R.string.k2go_dash_update : R.string.k2go_dash_rebuild,
                        BrandDialog.Role.PRIMARY,
                        checked -> org.appdevforall.k2go.dashboard.presentation.LowMemoryGate.guard(
                                host.requireActivity(), () -> start(host, anchor, checked)))
                .setNegative(android.R.string.cancel, null)
                .show();
    }

    /** ADFA-5051: route by the installed dash-node version. >= 1.2.0 updates live over REST; older
     *  installs take the proot rebuild once as a bridge to 1.2.0. The version read hits disk, so it
     *  runs off the main thread; the routing itself is posted back to the UI. */
    private static void start(@NonNull Fragment host, @NonNull View anchor, boolean updateSite) {
        final Context app = host.requireContext().getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        AppExecutors.get().io().execute(() -> {
            // ADFA-5062: the rebuild's execution class genuinely depends on state (the installed
            // dash-node version), so resolve the class first and build the Operation with it — the
            // pattern Operation's contract prescribes for a state-dependent class — instead of
            // forking on a bare boolean. dash-node >= 1.2.0 rebuilds itself LIVE over REST; older
            // installs take the STOPPED proot rebuild once as a bridge to 1.2.0.
            final Operation.ExecutionClass cls = classFor(app);
            final Operation op = Operation.of("dashboard", Operation.Kind.APP_INSTALL, cls);
            main.post(() -> {
                if (!host.isAdded()) return;
                // ADFA-5339: the site refresh only applies to the LIVE REST path; the proot bridge rebuild
                // (< 1.2.0) has no site step, so the checkbox is simply not carried there.
                if (op.isLive()) {
                    // K2GO-395 (ADR-395): the LIVE path is a REST-heavy transfer -- the box git-fetches
                    // and blue-green rebuilds over the device's default network. Prompt before spending
                    // metered data. Like FQR (a user-driven Operation, not a banked ContentType), it is
                    // gated at the UI commit, not through ContentAdmission -- which already defers TO a
                    // dashboard update, so routing it there would be circular. The only POST path is
                    // startRest -> DashboardRebuildService ACTION_START (ATTACH re-owns without POSTing),
                    // so this one gate covers it. No queue to fall back on: a decline just does not start.
                    org.appdevforall.k2go.networkpolicy.presentation.NetworkPolicyGate.guardHeavyStart(
                            host.requireActivity(), () -> startRest(host, anchor, updateSite));
                } else {
                    // K2GO-588: the proot rebuild (dash-node older than 1.2.0) also fetches, so it
                    // asks first too.
                    org.appdevforall.k2go.networkpolicy.presentation.NetworkPolicyGate.guardHeavyStart(
                            host.requireActivity(), () -> startProot(host));
                }
            });
        });
    }

    private static Operation.ExecutionClass classFor(@NonNull Context app) {
        return DashboardVersion.atLeast(DashboardVersion.installed(app), 1, 2, 0)
                ? Operation.ExecutionClass.LIVE
                : Operation.ExecutionClass.STOPPED;
    }

    /** K2GO-658: a feature that needs a newer dashboard starts the update for the user's own request (for
     *  example random passwords). Same checks as the card, in the same order, but the confirm dialog is the
     *  consent gate with the texts of the feature. It also refreshes the website from the same clone
     *  (K2GO-668): a module that needs the update can add a card to the home page, and an old box has
     *  the page of its bake. {@code onLiveStarted}
     *  runs only when a live update runs (started now, or already running), never on a decline. Below
     *  1.2.0 the stopped rebuild opens its own screen and the feature does not continue by itself. */
    public static void startForFeature(@NonNull androidx.fragment.app.FragmentActivity act, @NonNull View anchor,
                                       @NonNull CharSequence offlineMsg, @NonNull CharSequence meteredMsg,
                                       @NonNull Runnable onLiveStarted) {
        if (DashboardRebuildService.isRunning()) { onLiveStarted.run(); return; }
        if (org.appdevforall.k2go.env.EnvironmentLock.isHeld(act)) {
            Snackbars.make(anchor, org.appdevforall.k2go.util.BusyMessage.resFor(act)).show();
            return;
        }
        if (!org.appdevforall.k2go.networkpolicy.data.AndroidNetworkClassifier.hasInternet(act)) {
            Snackbars.make(anchor, R.string.k2go_netpolicy_offline).show();
            return;
        }
        org.appdevforall.k2go.dashboard.presentation.LowMemoryGate.guard(act, () -> {
            final Context app = act.getApplicationContext();
            final Handler main = new Handler(Looper.getMainLooper());
            AppExecutors.get().io().execute(() -> {
                final boolean live = classFor(app) == Operation.ExecutionClass.LIVE;
                main.post(() -> {
                    if (act.isFinishing() || act.isDestroyed()) return;
                    org.appdevforall.k2go.networkpolicy.presentation.NetworkPolicyGate.guardThisAction(act, () -> {
                        if (live) {
                            DashboardRebuildService.start(app, true);
                            onLiveStarted.run();
                        } else {
                            startProot(act);
                        }
                    }, () -> { }, offlineMsg, meteredMsg);
                });
            });
        });
    }

    /** Kick the foreground proot rebuild service and open the guarded progress screen (flagged as a
     *  rebuild so it stays on the animation and blocks leaving until the rebuild finishes). */
    private static void startProot(@NonNull Fragment host) { startProot(host.requireActivity()); }

    private static void startProot(@NonNull android.app.Activity host) {
        Context ctx = host;
        Intent svc = new Intent(ctx, InstallService.class)
                .setAction(InstallService.ACTION_REBUILD_DASHBOARD);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(svc);
        else ctx.startService(svc);
        host.startActivity(new Intent(ctx, SetupProgressActivity.class)
                .putExtra(SetupProgressActivity.EXTRA_REBUILD, true));
    }

    /** ADFA-5333: live REST update in the background. Hand off to DashboardRebuildService (foreground
     *  notification) and let the user go — the service POSTs the rebuild and polls the box until it
     *  reports done/error, with no time cap. A visible dashboard card refreshes on the service's
     *  completion broadcast; nothing pins this screen. */
    private static void startRest(@NonNull Fragment host, @NonNull View anchor, boolean updateSite) {
        // K2GO-395: this now runs deferred behind the metered consent dialog, so the host fragment may
        // have detached (config change / navigation) before the user taps Continue. Bail before
        // requireContext() would throw -- consistent with the isAdded() guard already used for the
        // snackbar below and with KolibriConfirmFragment.commitLive. The update is not banked, so a
        // dropped start on this rare window is re-triggerable from the card, not a lost queue item.
        if (!host.isAdded()) return;
        DashboardRebuildService.start(host.requireContext().getApplicationContext(), updateSite);
        Snackbars.make(anchor, R.string.k2go_dash_update_started).show();
    }

    /** ADFA-5333: reverse gate for LIVE content downloads (ZIM/Books/Kolibri). Those run on the server
     *  and don't consult EnvironmentLock, so they need an explicit check: a dashboard update in flight
     *  restarts dash-node and would break an in-flight download. Returns true (and shows a refusal on
     *  {@code anchor}) when a download must NOT start now. Deep-env ops don't need this — they read the
     *  same fact through EnvironmentLock.isHeld (Holder.DASHBOARD). */
    public static boolean blockedByUpdate(@NonNull View anchor) {
        if (DashboardRebuildService.isRunning()) {
            Snackbars.make(anchor, R.string.k2go_busy_dashboard).show();
            return true;
        }
        return false;
    }
}
