/*
 * ============================================================================
 * Name        : DashboardFirstWait.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-682. The one owner of a job that waits for a dash-node update: a content update, or
 *               (K2GO-668) a module install that needs a newer dash-node. App-scoped
 *               like SecurePasswordsRequests: the dash-node update runs in a foreground service and
 *               outlives every screen, so the wait does too. It listens to the signals that
 *               DashboardRebuildService already sends, reads the installed version again from the box
 *               files, and starts the content update itself when the box meets the minimum
 *               (DashNodeFirst.afterUpdate).
 *
 *               One source per fact: "is an update running" and its percent and time left stay with
 *               DashboardRebuildService; this class only knows which content waits (one at a time).
 *               Lifecycle: a view sets the wait after the user agreed; the end signal of the update
 *               clears it (every end path of the service sends one, also onDestroy). Nothing is stored on
 *               disk: if the process dies, the next tap reads the version again and starts at once when
 *               the box is new enough. Use it on the main thread.
 * ============================================================================
 */
package org.appdevforall.k2go.liveupdate.presentation;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.appdevforall.k2go.dependency.domain.DashNodeFirst;
import org.appdevforall.k2go.networkpolicy.data.NetworkCostAdmission;
import org.appdevforall.k2go.networkpolicy.domain.NetworkPolicyDecision;
import org.appdevforall.k2go.redesign.ContentUpdater;
import org.appdevforall.k2go.redesign.DashboardRebuildService;
import org.appdevforall.k2go.redesign.DashboardVersion;
import org.appdevforall.k2go.util.AppExecutors;

public final class DashboardFirstWait {

    private static final String TAG = "DashboardFirstWait";

    /** How a wait ended. STARTED: the content update runs now. DEFERRED: the box is ready, but the content
     *  update could not start here (the network now costs money and the user did not agree to it, or
     *  Android does not let the app start a download while it is in the background); a tap starts it. */
    public enum Outcome { STARTED, DEFERRED, NOT_UPDATED, STILL_BELOW }

    /** K2GO-668: a job other than a content update that waits here. It keeps no Activity: the update takes
     *  minutes, and the screen of the tap can be gone at its end. */
    public interface Job {
        /** The box is new enough now: start the job from the screen in front, or tell the user to tap again.
         *  {@code costChanged}: the network costs money now, and it did not when the user agreed to the wait. */
        void start(@NonNull Context app, boolean costChanged);
        /** The wait ended with no start (NOT_UPDATED or STILL_BELOW). */
        void ended(@NonNull Context app, @NonNull Outcome outcome);
    }

    private static DashboardFirstWait instance;

    @MainThread
    public static DashboardFirstWait of(@NonNull Context ctx) {
        if (instance == null) instance = new DashboardFirstWait(ctx.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** The key of the job that waits: a ContentUpdater, or the Job of a module install. */
    @Nullable private Object waiting;
    @Nullable private int[] min;
    /** True when the user agreed to both updates on a network that costs money (or with Keep offline). */
    private boolean costAgreed;
    @Nullable private Outcome outcome;
    @Nullable private ContentUpdater outcomeFor;
    @Nullable private Runnable listener;
    /** How many RUNNING signals came during this wait. The service sends one again when the box refuses a
     *  cancel; a view compares it with the count at its cancel tap. In memory, cleared with the wait. */
    private int runningSignals;

    private DashboardFirstWait(Context app) {
        this.app = app;
        final IntentFilter filter = new IntentFilter(DashboardRebuildService.ACTION_STATE);
        filter.addAction(DashboardRebuildService.ACTION_PROGRESS);
        ContextCompat.registerReceiver(app, new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (waiting == null) return;
                if (DashboardRebuildService.ACTION_PROGRESS.equals(i.getAction())) { notifyListener(); return; }
                final String state = i.getStringExtra(DashboardRebuildService.EXTRA_STATE);
                if (state == null) return;
                if (DashboardRebuildService.STATE_RUNNING.equals(state)) { runningSignals++; notifyListener(); return; }
                final boolean finished = DashboardRebuildService.STATE_DONE.equals(state);
                final Object u = waiting;
                AppExecutors.get().io().execute(() -> {
                    final String version = DashboardVersion.installed(app);
                    main.post(() -> {
                        // A new run started meanwhile: its end decides. Another wait replaced this one: ignore.
                        if (DashboardRebuildService.isRunning() || waiting != u) return;
                        end(DashNodeFirst.afterUpdate(finished, version, min));
                    });
                });
            }
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    /** {@code u} waits for the dash-node update that runs now (started or joined), after the user agreed.
     *  {@code minimum} null: any finished update lets it start. False when another content update waits
     *  already: one at a time, so a second request never replaces the first. */
    public boolean waitFor(@NonNull ContentUpdater u, @Nullable int[] minimum) {
        return waitForJob(u, minimum);
    }

    /** K2GO-668: {@code job} (a module install) waits for the dash-node update that runs now, after the
     *  user agreed. The same rules as a content update: one job at a time. */
    public boolean waitFor(@NonNull Job job, @Nullable int[] minimum) {
        return waitForJob(job, minimum);
    }

    private boolean waitForJob(@NonNull Object u, @Nullable int[] minimum) {
        if (waiting != null && waiting != u) return false;
        if (waiting != u) runningSignals = 0;
        waiting = u;
        min = minimum;
        // The user agreed now. When the network costs money now, that agreement names both updates.
        costAgreed = NetworkCostAdmission.admitNow(app).decision != NetworkPolicyDecision.ALLOW;
        outcome = null;
        outcomeFor = null;
        notifyListener();
        return true;
    }

    public boolean waitsFor(@NonNull ContentUpdater u) { return waiting == u; }

    /** The RUNNING signals of this wait so far. */
    public int runningSignals() { return runningSignals; }

    /** True when some job waits (a content update or a module install). */
    public boolean waits() { return waiting != null; }

    /** K2GO-668: the module install that waits, or null (no wait, or a content update waits). */
    @Nullable
    public Job waitingJob() { return waiting instanceof Job ? (Job) waiting : null; }

    /** The end of the last wait of {@code u}, one time: the view that shows it takes it. Null when none. */
    @Nullable
    public Outcome takeOutcome(@NonNull ContentUpdater u) {
        if (outcomeFor != u) return null;
        final Outcome o = outcome;
        outcome = null;
        outcomeFor = null;
        return o;
    }

    /** Observe changes on the main thread. One view at a time, like ContentUpdater. */
    public void setListener(@Nullable Runnable onChange) { listener = onChange; }

    /** Detach {@code onChange} only if it is still the listener, so a closing view never detaches another. */
    public void clearListener(@NonNull Runnable onChange) {
        if (listener == onChange) listener = null;
    }

    private void end(DashNodeFirst.After after) {
        final Object u = waiting;
        waiting = null;
        min = null;
        if (u == null) return;
        Outcome o = after == DashNodeFirst.After.START ? Outcome.STARTED
                : after == DashNodeFirst.After.STILL_BELOW ? Outcome.STILL_BELOW : Outcome.NOT_UPDATED;
        if (u instanceof Job) {
            // A module install: it shows its own end (its screen, or a message on the screen in front).
            final Job job = (Job) u;
            if (o == Outcome.STARTED) {
                job.start(app, !costAgreed && NetworkCostAdmission.admitNow(app).decision != NetworkPolicyDecision.ALLOW);
            } else {
                job.ended(app, o);
            }
            notifyListener();
            return;
        }
        final ContentUpdater c = (ContentUpdater) u;
        if (o == Outcome.STARTED) o = startContent(c);
        outcome = o;
        outcomeFor = c;
        notifyListener();
    }

    /** The content update starts here, not in a view, so it also starts when no screen shows it. */
    private Outcome startContent(@NonNull ContentUpdater u) {
        // The phone can move from Wi-Fi to mobile data during the dash-node update (minutes on a slow phone).
        if (!costAgreed && NetworkCostAdmission.admitNow(app).decision != NetworkPolicyDecision.ALLOW) {
            return Outcome.DEFERRED;
        }
        // An earlier run that ended with no screen left its finished session; a new run starts clean.
        if (!u.isRunning() && (u.isComplete() || u.hasFailed())) u.finishSession();
        try {
            u.start(app);
            return Outcome.STARTED;
        } catch (IllegalStateException e) {
            // ForegroundServiceStartNotAllowedException (a subclass) when the app is in the background at
            // targetSdk 31+. No new state: the box is ready, so the next tap starts the update at once.
            Log.w(TAG, "content update deferred: background start not allowed (" + e + ")");
            return Outcome.DEFERRED;
        }
    }

    private void notifyListener() {
        if (listener != null) listener.run();
    }
}
