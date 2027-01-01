/*
 * ============================================================================
 * Name        : DashboardRebuildService.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-5333. Runs the LIVE (REST) dash-node update in the background instead of behind a
 *               blocking modal. The dashboard is a REST API with a blue-green self-rebuild: the box does
 *               the work detached (POST /system/dashboard/rebuild returns 202, then stages/smoke-tests/
 *               atomically swaps and rolls back on failure). This foreground service owns only a
 *               notification and the status poll, so the user navigates freely while it runs.
 *
 *               Completion is the SERVER'S signal, not a clock: it polls the rebuild status until the box
 *               reports a terminal state (done | error) — there is no fixed time cap. A `running` state,
 *               or the brief unreachable window while dash-node restarts mid-swap, just means "keep
 *               waiting". State changes are broadcast ({@link #ACTION_STATE}: running | done | error) so a
 *               visible dashboard card shows an in-progress indicator and refreshes on completion; a
 *               static {@link #isRunning()} lets a card that opens mid-update pick the indicator up.
 *
 *               The ongoing notification is the way back to that indicator: it is not dismissible while
 *               the update runs, and tapping it deep-links to the dashboard card (Module management ->
 *               Dashboard) rather than cancelling. On a terminal state it becomes a dismissible result.
 *
 *               Scope: the live REST path only (dash-node >= 1.2.0, routed here by DashboardRebuild). The
 *               proot bridge path (< 1.2.0) genuinely stops the box and keeps its own guarded screen.
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.dashboard.domain.RebuildPhase;
import org.appdevforall.k2go.dashboard.domain.RebuildProgress;
import org.appdevforall.k2go.install.presentation.EtaText;

public final class DashboardRebuildService extends Service {

    private static final String CHANNEL_ID = "dashboard_update_channel";
    private static final int NOTIFICATION_ID = org.appdevforall.k2go.notifications.NotificationIds.DASHBOARD_REBUILD;

    public static final String ACTION_START = "org.iiab.controller.DASHBOARD_UPDATE_START";
    /** ADFA-5333: re-own an already-running rebuild (poll only, never POST a new one). */
    public static final String ACTION_ATTACH = "org.iiab.controller.DASHBOARD_UPDATE_ATTACH";
    /** ADFA-5333: request a clean cancel (from the notification action or the card button). */
    public static final String ACTION_CANCEL = "org.iiab.controller.DASHBOARD_UPDATE_CANCEL";
    /** App-internal broadcast on every state change so a visible card can reflect it live. */
    public static final String ACTION_STATE = "org.iiab.controller.DASHBOARD_UPDATE_STATE";
    public static final String EXTRA_STATE = "state";
    /** ADFA-5339: carry the "also refresh the served website" choice from the confirm dialog to the POST. */
    public static final String EXTRA_SITE = "update_site";
    public static final String STATE_RUNNING = "running";
    public static final String STATE_DONE = "done";
    public static final String STATE_ERROR = "error";
    public static final String STATE_CANCELLED = "cancelled";
    /** K2GO-383: per-tick progress for a visible card. Its own action, so the state receiver is
     *  untouched. {@link #EXTRA_PERCENT} is 0-100 (or -1 while indeterminate); {@link #EXTRA_ETA_SECONDS}
     *  is seconds to 100 (or -1 when unknown). */
    public static final String ACTION_PROGRESS = "org.iiab.controller.DASHBOARD_UPDATE_PROGRESS";
    public static final String EXTRA_PERCENT = "percent";
    public static final String EXTRA_ETA_SECONDS = "eta_seconds";
    /** K2GO-383: the rebuild log tail, carried on the same tick so a visible card feeds its Details panel
     *  from this one poll instead of running a second /rebuild/log loop of its own. */
    public static final String EXTRA_LOG = "log";

    private static final long POLL_MS = 2500L;
    /**
     * ADFA-5343 (Phase 3B): a wall-clock backstop so a WEDGED rebuild cannot defer the reconciler forever
     * (it defers while this holds the lock — DASHBOARD self-restarts the server, ADR-5343a). Completion is
     * normally the server's own signal with no time cap; this only catches a rebuild that never reaches a
     * terminal state.
     *
     * ADR-5343a §12: device measurement (recompile 1.2.7→1.2.9 in-proot) showed real builds up to ~12 min
     * on the slowest device (HMD TA-1039), so the original 5 min sat BELOW real Oppo/HMD builds and
     * false-fired mid-build. INTERIM: a conservative cap set safely above the worst real build (30 min) —
     * it never trips a slow-but-live rebuild (which would release the lock and let the reconciler interfere
     * mid-swap), only a truly-hung one. TARGET (dashboard/rebuild follow-up, §12): replace with a
     * no-CPU-for-N movement backstop, the P4 module-stall-detector shape, device-independent.
     */
    private static final long REBUILD_STALL_MS = 30 * 60_000L;

    /** True while a background rebuild is in flight, so a card opening mid-update shows the indicator
     *  without waiting for a broadcast. Process-scoped; resets to false if the process is recreated. */
    private static volatile boolean RUNNING = false;
    public static boolean isRunning() { return RUNNING; }

    /** K2GO-682: the percent of the running update, or -1 while it is not known. Between two runs it is -1,
     *  so a screen that shows a run before its service starts never reads the numbers of the last run. */
    public static int lastPercent() { return RUNNING ? lastPercent : -1; }

    /** K2GO-682: the seconds left of the running update, or -1 while it is not known (also between runs). */
    public static long lastEtaSeconds() { return RUNNING ? lastEtaSeconds : -1L; }
    /** K2GO-682: the log of the running update, from the same poll; empty when none runs. */
    public static String lastLog() { return RUNNING ? lastLog : ""; }

    private final Handler poller = new Handler(Looper.getMainLooper());
    private boolean started = false;    // one rebuild per service instance; ignore re-delivered starts
    private boolean cancelling = false; // a cancel request is in flight; ignore repeats
    private long startedAtMs = 0L;      // ADFA-5343 (Phase 3B): monotonic start, for the stall backstop

    // K2GO-383: the persistent owner of rebuild progress. This service outlives the card's recreation
    // (minimize / reopen from the notification), so the current phase and when it began live HERE on a
    // continuous clock: not in the fragment, where they reset to 0 on every recreation. percent + eta
    // are derived each poll and pushed to both the notification and a visible card.
    private RebuildPhase progressPhase = RebuildPhase.NONE;
    /** K2GO-658: this run sent its end. A box call that was already on its way must not poll again, show
     *  numbers, or send a second end: that could end the next run. */
    private boolean ended;
    /** For stopSelf(id): a start that is already queued keeps the service, and its foreground promise. */
    private int lastStartId;
    /** A run asked for after this one ended; the next instance does it. */
    @Nullable private Intent nextRun;
    private long phaseStartMs = 0L;
    // K2GO-682: static so a screen that joins a running update reads the last numbers at once (one source;
    // the broadcasts carry the same values). Reset at each new run.
    private static volatile int lastPercent = -1;
    private static volatile long lastEtaSeconds = -1L;
    private static volatile String lastLog = "";

    /** Kick a NEW background live update (POST + poll). ADFA-5339: {@code updateSite} also refreshes the
     *  served landing page in the same run (default on, from the confirm dialog's checkbox). */
    public static void start(Context ctx, boolean updateSite) {
        ContextCompat.startForegroundService(ctx,
                new Intent(ctx, DashboardRebuildService.class).setAction(ACTION_START)
                        .putExtra(EXTRA_SITE, updateSite));
    }

    /** Re-own a rebuild that is ALREADY running on the box (e.g. our process was killed mid-update): poll
     *  it to completion and restore the notification, but never POST a new rebuild — so a card that sees
     *  the box still building can attach without risking a second run if the original just finished. */
    public static void attach(Context ctx) {
        ContextCompat.startForegroundService(ctx,
                new Intent(ctx, DashboardRebuildService.class).setAction(ACTION_ATTACH));
    }

    @Override public void onCreate() { super.onCreate(); createNotificationChannel(); }
    @Nullable @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Every startForegroundService() must be answered by startForeground(), including a redundant
        // start delivered while a rebuild is already in flight (user re-taps Rebuild) or a cancel request
        // — otherwise the system raises "did not call startForeground". It's idempotent, so satisfy the
        // contract first.
        lastStartId = startId;
        startForeground(NOTIFICATION_ID, buildOngoing());
        final String action = intent != null ? intent.getAction() : null;
        if (ended) {
            // K2GO-658: this instance is on its way out. A new run gets its own instance, so a late call of
            // the old run can never reach it.
            if (ACTION_START.equals(action) || ACTION_ATTACH.equals(action)) nextRun = new Intent(intent);
            // False while a later start is queued: that one decides, so the run is sent again only once.
            if (stopSelfResult(startId) && nextRun != null) {
                ContextCompat.startForegroundService(getApplicationContext(), nextRun);
                nextRun = null;
            }
            return START_NOT_STICKY;
        }
        if (ACTION_CANCEL.equals(action)) { requestCancel(); return START_NOT_STICKY; }
        if (started) return START_NOT_STICKY;
        started = true;
        lastPercent = -1; lastEtaSeconds = -1L; lastLog = "";   // K2GO-682: a new run starts with no numbers (before RUNNING)
        RUNNING = true;
        // K2GO-557: a fresh run (start or re-own) clears any stale unacked failure from a previous attempt.
        UpdateStatusCache.setPendingFailure(this, false);
        startedAtMs = android.os.SystemClock.elapsedRealtime();   // ADFA-5343 (Phase 3B): arm the stall backstop
        broadcastState(STATE_RUNNING);
        if (ACTION_ATTACH.equals(action)) {
            // Re-own: the box is already building, so just poll to completion (a first poll that finds
            // done/error finishes at once — no new rebuild is ever launched).
            pollStatus();
        } else {
            final boolean updateSite = intent == null || intent.getBooleanExtra(EXTRA_SITE, true);
            DashboardClient.rebuildStart(updateSite, new DashboardClient.RebuildStartCb() {
                @Override public void onStarted(boolean alreadyRunning) { pollStatus(); }
                @Override public void onErr(String message) { finish(STATE_ERROR, R.string.k2go_dash_live_start_failed); }
            });
        }
        return START_NOT_STICKY;
    }

    /** ADFA-5333: ask the box to cancel. On success stop cleanly (the box left the live dashboard as it
     *  was); if it's too late (promoting) or unreachable, keep running and let the update finish — the
     *  swap is seconds away, so a half-cancel is worse than letting it complete. */
    private void requestCancel() {
        if (cancelling) return;
        cancelling = true;
        DashboardClient.rebuildCancel(new DashboardClient.RebuildCancelCb() {
            @Override public void onResult(boolean cancelled, boolean promoting) {
                if (ended) return;
                if (cancelled) { finishCancelled(); return; }
                cancelling = false;
                // Not cancelled. If this instance isn't actually running a rebuild (a stale cancel-only
                // start on an old notification), clear the device side so no orphan notification lingers.
                if (!started) { finishCancelled(); return; }
                // Still updating: re-assert RUNNING so a visible card re-enables its Cancel, then say why.
                broadcastState(STATE_RUNNING);
                toast(promoting ? R.string.k2go_dash_cancel_too_late : R.string.k2go_dash_cancel_failed);
            }
            @Override public void onErr(String message) {
                if (ended) return;
                cancelling = false;
                if (!started) { finishCancelled(); return; }   // couldn't reach the box, nothing to keep
                broadcastState(STATE_RUNNING);                  // update keeps going; let the card retry
                toast(R.string.k2go_dash_cancel_failed);
            }
        });
    }

    /** Cancelled cleanly: drop the poll and the notification entirely (leave nothing behind) and tell a
     *  visible card to re-enable Rebuild. */
    private void finishCancelled() {
        if (ended) return;
        ended = true;
        poller.removeCallbacksAndMessages(null);
        RUNNING = false;
        stopForeground(Service.STOP_FOREGROUND_REMOVE);
        broadcastState(STATE_CANCELLED);
        stopSelf(lastStartId);
    }

    private void toast(@StringRes int msgRes) {
        android.widget.Toast.makeText(getApplicationContext(), msgRes, android.widget.Toast.LENGTH_LONG).show();
    }

    /** Poll the box until it reports a terminal state. No time cap: completion is the server's signal
     *  (done/error), not a clock. A `running` state or a transient unreachable window (dash-node
     *  restarting during the swap) just means "keep waiting". */
    private void pollStatus() {
        if (ended) return;
        DashboardClient.rebuildStatus(new DashboardClient.RebuildStatusCb() {
            @Override public void onState(String state) {
                if (STATE_DONE.equals(state)) { finish(STATE_DONE, R.string.k2go_dash_live_done); return; }
                if (STATE_ERROR.equals(state)) { finish(STATE_ERROR, R.string.k2go_dash_live_error); return; }
                pollProgressThenSchedule();   // running: refresh percent/eta from the log, then re-poll
            }
            @Override public void onErr(String message) { schedule(); }   // restarting mid-swap; keep waiting
        });
    }

    /** K2GO-383: fetch the rebuild log, derive percent + eta, push them to the notification and a visible
     *  card, then schedule the next poll. A missing or transient log keeps the current notification and
     *  keeps polling (the status poll above owns the terminal verdict). */
    private void pollProgressThenSchedule() {
        DashboardClient.rebuildLog(new DashboardClient.RebuildLogCb() {
            @Override public void onLines(java.util.List<String> lines) {
                publishProgress(android.text.TextUtils.join("\n", lines));
                schedule();
            }
            @Override public void onErr(String message) { schedule(); }
        });
    }

    /** Derive the phase from the log and the percent/eta from the continuous phase clock kept here (so it
     *  survives the card's recreation), update the ongoing notification, and broadcast for a visible card. */
    private void publishProgress(String log) {
        if (ended) return;
        RebuildPhase phase = RebuildProgress.phaseOf(log);
        // K2GO-658: nothing seen of this run yet, and the log already ended: it is the log of the last run.
        if (progressPhase == RebuildPhase.NONE && RebuildProgress.isOfEndedRun(log)) {
            phase = RebuildPhase.NONE;
            log = "";
        }
        if (phase != progressPhase) {
            progressPhase = phase;
            phaseStartMs = android.os.SystemClock.elapsedRealtime();
        }
        if (phase == RebuildPhase.NONE) {
            lastPercent = -1; lastEtaSeconds = -1L;   // no marker yet -> indeterminate
        } else {
            long elapsed = android.os.SystemClock.elapsedRealtime() - phaseStartMs;
            lastPercent = RebuildProgress.percentFor(phase, elapsed);
            lastEtaSeconds = RebuildProgress.etaSecondsFor(phase, elapsed);
        }
        lastLog = log != null ? log : "";
        NotificationManager m = getSystemService(NotificationManager.class);
        if (m != null) m.notify(NOTIFICATION_ID, buildOngoing());
        sendBroadcast(new Intent(ACTION_PROGRESS).setPackage(getPackageName())
                .putExtra(EXTRA_PERCENT, lastPercent).putExtra(EXTRA_ETA_SECONDS, lastEtaSeconds)
                .putExtra(EXTRA_LOG, log));   // same poll feeds the card's Details panel
    }

    private void schedule() {
        if (ended) return;
        // ADFA-5343 (Phase 3B): the stall backstop. A rebuild that never reaches terminal within
        // REBUILD_STALL_MS is failed here so RUNNING clears, the lock drops, and the reconciler resumes
        // (blue-green rolls back on failure, so failing a wedged rebuild is safe). A live rebuild reaches
        // done/error long before this; only a genuinely stuck one hits it.
        if (startedAtMs > 0L
                && android.os.SystemClock.elapsedRealtime() - startedAtMs > REBUILD_STALL_MS) {
            finish(STATE_ERROR, R.string.k2go_dash_live_error);
            return;
        }
        poller.postDelayed(this::pollStatus, POLL_MS);
    }

    /** Terminal: replace the ongoing notification with a final dismissible one, broadcast the result so a
     *  visible card hides the indicator and refreshes in place, then stop. */
    private void finish(String state, @StringRes int msgRes) {
        if (ended) return;
        ended = true;
        poller.removeCallbacksAndMessages(null);
        RUNNING = false;
        if (STATE_ERROR.equals(state)) {
            // K2GO-557: the failure is surfaced IN-APP (DashUpdateFailureDialog), not as a system
            // notification. Set the single pending-failure flag BEFORE broadcasting, so a visible card
            // reads it fresh and a failure with no screen watching re-shows on the next foreground. Drop
            // the ongoing progress notification: no silent "success-looking" final for an error.
            UpdateStatusCache.setPendingFailure(this, true);
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
        } else {
            if (STATE_DONE.equals(state)) {
                UpdateStatusCache.setPendingFailure(this, false);   // success clears it
                // K2GO-658: the saved "update available" is done. With Keep offline no check corrects it.
                UpdateStatusCache.save(this, false);
            }
            // Success: keep the notification on screen and replace it with the quiet final one.
            stopForeground(Service.STOP_FOREGROUND_DETACH);
            NotificationManager m = getSystemService(NotificationManager.class);
            if (m != null) m.notify(NOTIFICATION_ID, buildFinal(msgRes));
        }
        broadcastState(state);
        stopSelf(lastStartId);
    }

    @Override public void onDestroy() {
        poller.removeCallbacksAndMessages(null);
        if (started && !ended) {   // torn down early: no end was sent, and a screen or a request can wait for it
            ended = true;
            RUNNING = false;
            broadcastState(STATE_CANCELLED);
        }
        super.onDestroy();
    }

    private void broadcastState(String state) {
        sendBroadcast(new Intent(ACTION_STATE).setPackage(getPackageName()).putExtra(EXTRA_STATE, state));
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager m = getSystemService(NotificationManager.class);
            if (m == null) return;
            m.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, getString(R.string.k2go_dash_update_channel_name), NotificationManager.IMPORTANCE_LOW));
        }
    }

    /** Deep-link to Module management -> Dashboard (the card that shows the in-progress indicator), so the
     *  notification is a way back into the update rather than a dead end. */
    private PendingIntent openDashboardDetail() {
        // K2GO-382: the route now has one owner (OpReturnNavigator). This service was the reference
        // pattern; it now shares the mapping with every other deep-op instead of spelling its own.
        return OpReturnNavigator.notify(this, OpReturnNavigator.dashboardRebuild(this));
    }

    /** Ongoing "updating…" notification. Not dismissible and does NOT auto-cancel on tap — while the
     *  update runs it stays put as the way back to the in-app indicator. Carries a Cancel action. */
    private Notification buildOngoing() {
        // ADFA-5339: the Cancel action asks first. It can't show a dialog from the notification, so it
        // routes through a transparent confirm activity that signals ACTION_CANCEL only on a yes —
        // instead of firing the cancel straight at the service as it used to.
        PendingIntent cancel = PendingIntent.getActivity(this, 1,
                new Intent(this, DashboardCancelConfirmActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.k2go_dash_live_title))
                .setContentText(progressText())
                .setSmallIcon(R.drawable.ic_stat_k2go)
                .setContentIntent(openDashboardDetail())
                .setOngoing(true)
                .setAutoCancel(false)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOnlyAlertOnce(true)
                .addAction(0, getString(R.string.k2go_dash_cancel), cancel);
        // K2GO-383: determinate once the first phase marker is seen; indeterminate until then.
        if (lastPercent >= 0) b.setProgress(100, lastPercent, false);
        else b.setProgress(0, 0, true);
        return b.build();
    }

    /** K2GO-383: the ongoing notification text. "NN%  ~N min left" once a phase is known (eta reuses the
     *  install bar's EtaText, already localized), else the plain running label. */
    private String progressText() {
        if (lastPercent < 0) return getString(R.string.k2go_dash_live_running);
        return EtaText.percentAndEta(this, lastPercent, lastEtaSeconds);
    }

    /** Final SUCCESS notification: dismissible, auto-cancels on tap, quiet (LOW channel). A failure is
     *  surfaced in-app (K2GO-557, DashUpdateFailureDialog), so this final is only ever a success. */
    private Notification buildFinal(@StringRes int msgRes) {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.k2go_dash_live_title))
                .setContentText(getString(msgRes))
                .setSmallIcon(R.drawable.ic_stat_k2go)
                .setContentIntent(openDashboardDetail())
                .setAutoCancel(true)
                .setOngoing(false)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

}
