/*
 * ============================================================================
 * Name        : DashNodeGate.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-430. Gate a module install on the box dash-node version. Two mechanisms:
 *               HARD block : a module that declares a minimum (DashNodeRequirement, e.g. Forgejo -> 1.3.7)
 *               cannot install on a box below it; show a dialog and route to the dashboard update.
 *               SOFT suggest : for a batch, when a dashboard update is available, recommend updating first
 *               (Update / Install anyway). Reuses the existing version read (DashboardVersion, from the
 *               rootfs, no network/proot) and the cached update-check (UpdateStatusCache), so the gate is
 *               synchronous.
 *
 *               K2GO-668: the hard block asks one question, like a content update (K2GO-682): "Update
 *               dashboard" starts the dash-node update here, and the install waits for it in
 *               DashboardFirstWait (the one owner of a job that waits for dash-node). At its end the
 *               install starts by itself on the screen in front, through its usual path (the "Install
 *               now?" question, because the server pauses), or the next tap starts it.
 * ============================================================================
 */
package org.appdevforall.k2go.dependency.presentation;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentActivity;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.dependency.domain.DashNodeRequirement;
import org.appdevforall.k2go.liveupdate.presentation.DashboardFirstWait;
import org.appdevforall.k2go.redesign.DashboardRebuild;
import org.appdevforall.k2go.redesign.DashboardVersion;
import org.appdevforall.k2go.redesign.ModuleRetry;
import org.appdevforall.k2go.redesign.SetupLibraryActivity;
import org.appdevforall.k2go.networkpolicy.presentation.NetworkPolicyGate;
import org.appdevforall.k2go.redesign.SetupProgressActivity;
import org.appdevforall.k2go.ui.ForegroundActivityHolder;
import org.appdevforall.k2go.util.Snackbars;
import org.appdevforall.k2go.redesign.OpReturnNavigator;
import org.appdevforall.k2go.redesign.UpdateStatusCache;
import org.appdevforall.k2go.ui.dialog.BrandDialog;

public final class DashNodeGate {
    private DashNodeGate() {}

    /** True when the box dash-node is below {@code moduleKey}'s hard minimum (null key / no minimum = false).
     *  A null (unreadable) installed version blocks a module that HAS a minimum: do not install it against
     *  a dashboard we cannot verify. */
    public static boolean installBlocked(@NonNull Context ctx, @Nullable String moduleKey) {
        int[] min = DashNodeRequirement.minFor(moduleKey);
        return min != null && !DashboardVersion.atLeast(DashboardVersion.installed(ctx), min[0], min[1], min[2]);
    }

    /** K2GO-668: true while the install of {@code moduleKey} waits for the dash-node update. */
    public static boolean installWaits(@NonNull Context ctx, @Nullable String moduleKey) {
        final DashboardFirstWait.Job job = DashboardFirstWait.of(ctx).waitingJob();
        return job instanceof InstallAfterUpdate && ((InstallAfterUpdate) job).moduleKey.equals(moduleKey);
    }

    /** The first key below its dash-node minimum, or null. */
    @Nullable
    private static String firstBlocked(@NonNull Context ctx, @Nullable String[] keys) {
        if (keys == null) return null;
        for (String k : keys) if (installBlocked(ctx, k)) return k;
        return null;
    }

    /**
     * Gate a module install batch before it runs. If any banked module needs a newer dash-node than the
     * box has, block and route to the dashboard update. Otherwise, if a dashboard update is available,
     * suggest it first (Update / Install anyway). Otherwise run {@code onProceed} straight away.
     */
    public static void guardModuleBatch(@NonNull Activity act, @Nullable String[] bankedKeys, @NonNull Runnable onProceed) {
        String blocked = firstBlocked(act, bankedKeys);
        if (blocked != null) { showBlocked(act, blocked, new InstallAfterUpdate(blocked, false)); return; }
        if (UpdateStatusCache.updateAvailable(act)) { showSuggest(act, onProceed); return; }
        onProceed.run();
    }

    /**
     * Gate a single-module (re)install, e.g. a retry: returns false (and shows the block dialog) when the
     * module is below its dash-node minimum, true when it may proceed. Hard block only (a retry does not
     * carry the soft update suggestion). Covers the install paths that start the index directly, not via
     * the batch gate.
     */
    public static boolean allowInstall(@NonNull Context ctx, @Nullable String moduleKey) {
        if (installBlocked(ctx, moduleKey)) { showBlocked(ctx, moduleKey, new InstallAfterUpdate(moduleKey, true)); return false; }
        return true;
    }

    private static void showBlocked(@NonNull Context ctx, @NonNull String moduleKey, @NonNull InstallAfterUpdate job) {
        final FragmentActivity act = fragmentActivityOf(ctx);
        if (act != null) { askUpdateFirst(act, moduleKey, job); return; }
        new BrandDialog(ctx)
                .setTitle(R.string.k2go_dep_required_title)
                .setMessage(ctx.getString(R.string.k2go_dep_required_msg_fmt, DashNodeRequirement.minLabel(moduleKey)))
                .setPositive(R.string.k2go_dep_update_dashboard, BrandDialog.Role.PRIMARY, () -> openDashboard(ctx))
                .setNegative(android.R.string.cancel, null)
                .show();
    }

    private static void showSuggest(@NonNull Context ctx, @NonNull Runnable onProceed) {
        new BrandDialog(ctx)
                .setTitle(R.string.k2go_dep_suggest_title)
                .setMessage(R.string.k2go_dep_suggest_msg)
                .setPositive(R.string.k2go_dep_update_dashboard, BrandDialog.Role.PRIMARY, () -> openDashboard(ctx))
                .setNegative(R.string.k2go_dep_install_anyway, onProceed::run)
                // The suggestion is optional: dismissing it (back / tap-outside) proceeds with the install
                // the user already asked for, rather than silently swallowing it.
                .setOnCancel(onProceed::run)
                .show();
    }

    /** The FragmentActivity under {@code ctx} (a view can carry a themed wrapper of it), or null. */
    @Nullable
    private static FragmentActivity fragmentActivityOf(@Nullable Context ctx) {
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof FragmentActivity) return (FragmentActivity) ctx;
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return null;
    }

    /** K2GO-668: one question; "Update dashboard" starts the dash-node update, and the install waits for it. */
    private static void askUpdateFirst(@NonNull FragmentActivity act, @NonNull String moduleKey,
                                       @NonNull InstallAfterUpdate job) {
        final int[] min = DashNodeRequirement.minFor(moduleKey);
        final String label = DashNodeRequirement.minLabel(moduleKey);
        final DashboardFirstWait wait = DashboardFirstWait.of(act);
        final View anchor = act.findViewById(android.R.id.content);
        if (wait.waits()) { DashboardRebuild.blockedByUpdate(anchor); return; }   // one job waits at a time
        new BrandDialog(act)
                .setTitle(R.string.k2go_dep_required_title)
                .setMessage(act.getString(R.string.k2go_dep_required_msg_fmt, label))
                .setPositive(R.string.k2go_dep_update_dashboard, BrandDialog.Role.PRIMARY, () ->
                        DashboardRebuild.startForFeature(act, anchor,
                                act.getString(R.string.k2go_dep_install_offline_fmt, label),
                                act.getString(R.string.k2go_auth_update_metered_msg),
                                () -> {
                                    if (!wait.waitFor(job, min)) { DashboardRebuild.blockedByUpdate(anchor); return; }
                                    Snackbars.make(anchor, R.string.k2go_dep_install_waits).show();
                                }))
                .setNegative(android.R.string.cancel, null)
                .show();
    }

    /**
     * K2GO-668: the install that waits for the dash-node update. It keeps no Activity (the update takes
     * minutes): at the end it takes the screen in front. {@code retry} false: the "Install now" path of the
     * module screens (the modules stay in the install list); true: the Retry of the one failed module.
     */
    private static final class InstallAfterUpdate implements DashboardFirstWait.Job {
        @NonNull private final String moduleKey;
        private final boolean retry;

        InstallAfterUpdate(@NonNull String moduleKey, boolean retry) {
            this.moduleKey = moduleKey;
            this.retry = retry;
        }

        @Override
        public void start(@NonNull Context app, boolean costChanged) {
            // No screen in front (the app is in the background): the box is ready, so the next tap installs.
            final Activity front = ForegroundActivityHolder.current();
            if (front == null || front.isFinishing()) return;
            final View anchor = front.findViewById(android.R.id.content);
            if (retry && front instanceof SetupProgressActivity) {
                // The install screen of the failed module: the retry runs and shows there.
                ModuleRetry.fire(anchor, moduleKey, ((SetupProgressActivity) front)::moduleRetryStarted);
            } else if (retry && front instanceof SetupLibraryActivity) {
                // The module screens: the retry goes to the install screen, as a Retry tap there does.
                ModuleRetry.fire(anchor, moduleKey, () -> front.startActivity(
                        new Intent(front, SetupProgressActivity.class)
                                .putExtra(SetupProgressActivity.EXTRA_MODULE_RUN, true)));
            } else if (retry) {
                // Another screen (the user may read or watch content): the install stops the server, so it
                // does not start here; the user taps Retry again.
                Snackbars.make(anchor, R.string.k2go_dep_install_again).show();
            } else if (front instanceof SetupLibraryActivity) {
                // The usual path: the user answered "Install now?" before the update, so the install starts.
                // Only when the phone moved to mobile data during the update is the cost asked again.
                final SetupLibraryActivity lib = (SetupLibraryActivity) front;
                if (costChanged) NetworkPolicyGate.guardHeavyStart(lib, lib::startModuleRun); else lib.startModuleRun();
            } else {
                Snackbars.make(anchor, R.string.k2go_dep_install_again).show();
            }
        }

        @Override
        public void ended(@NonNull Context app, @NonNull DashboardFirstWait.Outcome outcome) {
            final Activity front = ForegroundActivityHolder.current();
            if (front == null || front.isFinishing()) return;
            final String text = outcome == DashboardFirstWait.Outcome.STILL_BELOW
                    ? front.getString(R.string.k2go_dep_install_still_below_fmt,
                            DashNodeRequirement.minLabel(moduleKey))
                    : front.getString(R.string.k2go_dep_install_dash_failed);
            Snackbars.make(front.findViewById(android.R.id.content), text).show();
        }
    }

    /** Open the dashboard detail (the Rebuild/Update card) so the user can update the dash-node. Reuses the
     *  canonical navigation intent instead of rebuilding it here. */
    private static void openDashboard(@NonNull Context ctx) {
        Intent i = OpReturnNavigator.dashboardRebuild(ctx);
        if (!(ctx instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }
}
