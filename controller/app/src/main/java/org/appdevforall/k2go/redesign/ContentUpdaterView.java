/*
 * ============================================================================
 * Name        : ContentUpdaterView.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-503. The single "Update <module>" inline flow, shared by every content updater
 *               (add-ons, build assets, and any future download module) through the ContentUpdater
 *               contract. It gates like the dashboard update (needs internet, then metered consent),
 *               then drives the module's durable job: a determinate bar with percent + speed + total
 *               ETA, a "Checking for updates..." state while the box has no percent yet, Pause /
 *               Resume (when the module supports it) and Cancel, injected right after the trigger.
 *
 *               One owner for the four things each module used to copy: the progress block, the
 *               status-line text (so it never just repeats the title), the terminal message (done /
 *               already-up-to-date / failed / cancelled, read from the job), and the listener
 *               lifecycle. The lifecycle guard distinguishes a not-yet-started session from a purged
 *               one, so the first paint never reports a fresh start as "cancelled".
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.a11y.presentation.ProgressSpeaker;
import org.appdevforall.k2go.dependency.domain.DashNodeFirst;
import org.appdevforall.k2go.dependency.domain.DashNodeRequirement;
import org.appdevforall.k2go.install.presentation.EtaText;
import org.appdevforall.k2go.liveupdate.presentation.DashboardFirstWait;
import org.appdevforall.k2go.networkpolicy.presentation.NetworkPolicyGate;
import org.appdevforall.k2go.ui.K2GoText;
import org.appdevforall.k2go.util.AppExecutors;
import org.appdevforall.k2go.util.ByteFormatter;
import org.appdevforall.k2go.util.Snackbars;

public final class ContentUpdaterView {

    private static final String JOB = "update:";
    private static final String DASH_JOB = "update:dashboard-first";
    /** Tag of the card and of the step 1 block: one of each under a trigger, also after a second tap. */
    private static final String DASH_CARD = "k2go-682-card";

    private ContentUpdaterView() {}

    /**
     * Gate (internet, then metered consent) then run the update with progress injected right after
     * {@code trigger}. The trigger stays in place (only disabled) as a visible anchor for the snackbar.
     *
     * K2GO-682: an update that declares a minimum dash-node (ContentUpdater.dashNodeRequirement) on a box
     * below it first asks, in place, to update dash-node, then shows the two steps. A dash-node update that
     * runs already restarts dash-node, so the content update waits for its end. DashboardFirstWait owns
     * the wait and starts the content update; this view only shows it.
     */
    public static void mount(@NonNull Activity act, @NonNull View trigger, @NonNull ContentUpdater u) {
        final DashboardFirstWait wait = DashboardFirstWait.of(act);
        // An end that no screen showed: a failure is said now, one time (the next tap goes on). DEFERRED and
        // STARTED need no text: this tap starts the update, or shows the one that runs.
        if (showFailedEnd(trigger, u, wait.takeOutcome(u))) return;
        if (wait.waitsFor(u)) { showDashboardStep(act, trigger, u, wait); return; }   // the screen opened again
        if (!org.appdevforall.k2go.networkpolicy.data.AndroidNetworkClassifier.hasInternet(act)) {
            Snackbars.make(trigger, act.getString(R.string.k2go_dash_needs_internet)).show();
            return;
        }
        final int[] min = DashNodeRequirement.minFor(u.dashNodeRequirement());
        final Context app = act.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        trigger.setEnabled(false);   // the version read is a file read: no second tap meanwhile
        AppExecutors.get().io().execute(() -> {
            final boolean below = DashNodeFirst.next(DashboardVersion.installed(app), min)
                    == DashNodeFirst.Step.UPDATE_FIRST;
            main.post(() -> {
                trigger.setEnabled(true);
                if (!trigger.isAttachedToWindow() || act.isFinishing() || act.isDestroyed()) return;
                if (u.isRunning()) {
                    // Its own job runs already (started from another screen): show it. A dash-node update
                    // now would restart dash-node in the middle of that job.
                    run(trigger, u, true, false);
                } else if (DashboardRebuildService.isRunning()) {
                    // A dash-node update restarts dash-node, so no content job may start now. A box that is
                    // new enough does not need that update: refuse, as for every live download. A box below
                    // the minimum joins it and starts after it (one content update waits at a time).
                    if (!below || wait.waits()) { DashboardRebuild.blockedByUpdate(trigger); return; }
                    NetworkPolicyGate.guardHeavyStart(act, () -> {
                        if (!trigger.isAttachedToWindow()) return;
                        // It ended while the consent dialog was open: no end signal will come, so ask again.
                        if (!DashboardRebuildService.isRunning()) { mount(act, trigger, u); return; }
                        if (!wait.waitFor(u, min)) { DashboardRebuild.blockedByUpdate(trigger); return; }
                        showDashboardStep(act, trigger, u, wait);
                    });
                } else if (below && act instanceof FragmentActivity) {
                    askDashboardFirst((FragmentActivity) act, trigger, u, min, wait);
                } else {
                    // Same metered gate as the dashboard update: the box downloads the content over the device network.
                    NetworkPolicyGate.guardHeavyStart(act, () -> run(trigger, u, false, false));
                }
            });
        });
    }

    /** K2GO-682: the question, in place under the trigger. Continue starts the dash-node update behind the
     *  usual checks (busy, internet, low memory, metered consent for this action). */
    private static void askDashboardFirst(@NonNull FragmentActivity act, @NonNull View trigger,
                                          @NonNull ContentUpdater u, @NonNull int[] min,
                                          @NonNull DashboardFirstWait wait) {
        final ViewGroup parent = (ViewGroup) trigger.getParent();
        if (parent == null || parent.findViewWithTag(DASH_CARD) != null || parent.findViewWithTag(DASH_JOB) != null) return;
        final Context c = trigger.getContext();
        final float d = c.getResources().getDisplayMetrics().density;
        final String label = DashNodeRequirement.minLabel(u.dashNodeRequirement());

        final LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        final int pad = Math.round(16 * d);
        card.setPadding(pad, pad, pad, Math.round(8 * d));
        card.setBackgroundResource(R.drawable.k2go_warn_bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        final int side = Math.round(20 * d);
        lp.leftMargin = side; lp.rightMargin = side; lp.topMargin = Math.round(8 * d);
        card.setLayoutParams(lp);
        card.setTag(DASH_CARD);

        final TextView msg = K2GoText.body(c, c.getString(R.string.k2go_live_update_needs_dash_fmt, label),
                R.color.k2go_warn_ink);
        msg.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);   // TalkBack reads it when it shows
        card.addView(msg);

        final LinearLayout buttons = new LinearLayout(c);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Math.round(4 * d);
        buttons.setLayoutParams(blp);
        final MaterialButton notNow = new MaterialButton(c, null, androidx.appcompat.R.attr.borderlessButtonStyle);
        notNow.setText(R.string.k2go_netpolicy_not_now);
        notNow.setTextColor(ContextCompat.getColor(c, R.color.k2go_warn_ink));
        buttons.addView(notNow);
        final MaterialButton go = new MaterialButton(c);
        go.setText(R.string.k2go_continue);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.leftMargin = Math.round(8 * d);
        buttons.addView(go, glp);
        card.addView(buttons);

        parent.addView(card, parent.indexOfChild(trigger) + 1);
        trigger.setEnabled(false);
        final Runnable close = () -> {
            if (card.getParent() == parent) parent.removeView(card);
            trigger.setEnabled(true);
        };
        notNow.setOnClickListener(v -> close.run());
        go.setOnClickListener(v -> {
            close.run();
            DashboardRebuild.startForFeature(act, trigger,
                    act.getString(R.string.k2go_live_update_offline_msg_fmt, label),
                    act.getString(R.string.k2go_live_update_metered_msg),
                    () -> {
                        if (!wait.waitFor(u, min)) { DashboardRebuild.blockedByUpdate(trigger); return; }
                        if (trigger.isAttachedToWindow()) showDashboardStep(act, trigger, u, wait);
                    });
        });
    }

    /** K2GO-682: step 1 of 2, the dash-node update. The numbers come from DashboardRebuildService through
     *  DashboardFirstWait; this view calculates nothing. When the wait ends, step 2 is the usual block. */
    private static void showDashboardStep(@NonNull Activity act, @NonNull View trigger, @NonNull ContentUpdater u,
                                          @NonNull DashboardFirstWait wait) {
        final ViewGroup parent = (ViewGroup) trigger.getParent();
        // A block that shows already draws this wait (a second Continue, or a tap while it runs).
        if (parent == null || !trigger.isAttachedToWindow() || parent.findViewWithTag(DASH_JOB) != null) return;
        final Context c = trigger.getContext();
        final float d = c.getResources().getDisplayMetrics().density;
        final int side = Math.round(20 * d);

        final LinearLayout block = new LinearLayout(c);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setTag(DASH_JOB);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.leftMargin = side; plp.rightMargin = side; plp.topMargin = Math.round(8 * d);
        block.setLayoutParams(plp);

        block.addView(stepLine(c, 1));
        final TextView label = mutedText(c);
        label.setText(R.string.k2go_dash_live_title);
        block.addView(label);
        final TextView status = mutedText(c);
        status.setMaxLines(1);
        status.setEllipsize(TextUtils.TruncateAt.END);
        block.addView(status);

        final LinearLayout barLine = new LinearLayout(c);
        barLine.setOrientation(LinearLayout.HORIZONTAL);
        barLine.setGravity(Gravity.CENTER_VERTICAL);
        final LinearProgressIndicator bar = new LinearProgressIndicator(c);
        bar.setIndeterminate(true);
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);   // the status line says the same
        barLine.addView(bar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView cancel = textButton(c, R.string.k2go_dash_cancel);
        barLine.addView(cancel);
        block.addView(barLine);

        parent.addView(block, parent.indexOfChild(trigger) + 1);
        trigger.setEnabled(false);
        // The same confirm and signal as the Cancel of the dashboard card; the wait ends on its signal. When
        // the box refuses the cancel, the service sends RUNNING again and Cancel comes back, as on that card.
        final int[] cancelSentAt = {-1};
        cancel.setOnClickListener(v -> DashboardCancelDialog.show(c, () -> {
            cancelSentAt[0] = wait.runningSignals();
            cancel.setEnabled(false);
            ContextCompat.startForegroundService(c.getApplicationContext(),
                    new android.content.Intent(c.getApplicationContext(), DashboardRebuildService.class)
                            .setAction(DashboardRebuildService.ACTION_CANCEL));
        }));

        final Runnable[] render = new Runnable[1];
        final View.OnAttachStateChangeListener detach = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(@NonNull View v) {}
            @Override public void onViewDetachedFromWindow(@NonNull View v) { if (render[0] != null) wait.clearListener(render[0]); }
        };
        render[0] = () -> {
            if (!trigger.isAttachedToWindow()) { wait.clearListener(render[0]); return; }
            if (wait.waitsFor(u)) {
                final int pct = DashboardRebuildService.lastPercent();
                bar.setIndeterminate(pct < 0);
                if (pct >= 0) bar.setProgressCompat(pct, true);
                status.setText(pct >= 0 ? EtaText.percentAndEta(c, pct, DashboardRebuildService.lastEtaSeconds())
                                        : c.getString(R.string.k2go_update_checking));
                ProgressSpeaker.report(trigger, DASH_JOB, label.getText(), null, pct, false);
                if (cancelSentAt[0] >= 0 && wait.runningSignals() > cancelSentAt[0]) {
                    cancelSentAt[0] = -1;
                    cancel.setEnabled(true);
                }
                return;
            }
            // The wait ended: this block goes, and the end shows.
            wait.clearListener(render[0]);
            trigger.removeOnAttachStateChangeListener(detach);
            ProgressSpeaker.forget(trigger, DASH_JOB);
            if (block.getParent() == parent) parent.removeView(block);
            trigger.setEnabled(true);
            final DashboardFirstWait.Outcome o = wait.takeOutcome(u);
            if (o == DashboardFirstWait.Outcome.STARTED) {
                run(trigger, u, true, true);   // DashboardFirstWait started it
            } else if (o == DashboardFirstWait.Outcome.DEFERRED) {
                mount(act, trigger, u);   // the box is ready: the usual checks again, then step 2
            } else {
                showFailedEnd(trigger, u, o);
            }
        };
        ProgressSpeaker.forget(trigger, DASH_JOB);
        trigger.addOnAttachStateChangeListener(detach);
        wait.setListener(render[0]);
        render[0].run();
    }

    /** The text of a wait that ended with no content update. True when it showed one. */
    private static boolean showFailedEnd(@NonNull View trigger, @NonNull ContentUpdater u,
                                         @Nullable DashboardFirstWait.Outcome o) {
        final Context c = trigger.getContext();
        if (o == DashboardFirstWait.Outcome.STILL_BELOW) {
            Snackbars.make(trigger, c.getString(R.string.k2go_live_update_still_below_fmt,
                    DashNodeRequirement.minLabel(u.dashNodeRequirement()))).show();
            return true;
        }
        if (o == DashboardFirstWait.Outcome.NOT_UPDATED) {
            Snackbars.make(trigger, c.getString(R.string.k2go_live_update_dash_failed)).show();
            return true;
        }
        return false;
    }

    private static TextView stepLine(@NonNull Context c, int step) {
        return K2GoText.label(c, c.getString(R.string.k2go_live_update_step_fmt, step, 2), R.color.k2go_ink);
    }

    private static TextView mutedText(@NonNull Context c) {
        return K2GoText.caption(c, "", R.color.k2go_muted);   // the same step as the block of step 2
    }

    private static TextView textButton(@NonNull Context c, int textRes) {
        final float d = c.getResources().getDisplayMetrics().density;
        final int hp = Math.round(12 * d), vp = Math.round(6 * d);
        final TextView b = new TextView(c);
        b.setText(textRes);
        b.setAllCaps(true);
        K2GoText.apply(b, R.style.TextAppearance_K2Go_Label, R.color.k2go_teal, false);
        b.setPadding(hp, vp, hp, vp);
        b.setMinHeight(Math.round(48 * d));
        b.setMinWidth(Math.round(48 * d));
        b.setGravity(Gravity.CENTER);
        return b;
    }

    /** {@code started}: DashboardFirstWait started the job already. {@code secondStep}: show "Step 2 of 2". */
    private static void run(@NonNull View trigger, @NonNull ContentUpdater u, boolean started, boolean secondStep) {
        final ViewGroup parent = (ViewGroup) trigger.getParent();
        if (parent == null || !trigger.isAttachedToWindow()) return;   // host went away during the gate
        final Context ctx = trigger.getContext().getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        final float d = trigger.getResources().getDisplayMetrics().density;
        final int side = Math.round(20 * d);

        final LinearLayout progress = new LinearLayout(trigger.getContext());
        progress.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.leftMargin = side; plp.rightMargin = side; plp.topMargin = Math.round(8 * d);
        progress.setLayoutParams(plp);

        if (secondStep) progress.addView(stepLine(trigger.getContext(), 2));
        final TextView label = new TextView(trigger.getContext());
        label.setText(u.titleRes());
        label.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        label.setTextColor(ContextCompat.getColor(trigger.getContext(), R.color.k2go_muted));
        progress.addView(label);

        final TextView statusLine = new TextView(trigger.getContext());
        statusLine.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        statusLine.setTextColor(ContextCompat.getColor(trigger.getContext(), R.color.k2go_muted));
        statusLine.setMaxLines(1);
        statusLine.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Math.round(2 * d);
        statusLine.setLayoutParams(slp);
        statusLine.setText(R.string.k2go_update_checking);   // first paint before any job state
        progress.addView(statusLine);

        final LinearLayout barLine = new LinearLayout(trigger.getContext());
        barLine.setOrientation(LinearLayout.HORIZONTAL);
        barLine.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams barLineLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLineLp.topMargin = Math.round(4 * d);
        barLine.setLayoutParams(barLineLp);

        final LinearProgressIndicator bar = new LinearProgressIndicator(trigger.getContext());
        bar.setIndeterminate(true);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bar.setLayoutParams(blp);
        barLine.addView(bar);

        final int hp = Math.round(12 * d), vp = Math.round(6 * d);
        final TextView pauseBtn = new TextView(trigger.getContext());
        if (u.supportsPauseResume()) {
            pauseBtn.setText(R.string.k2go_dl_pause);
            pauseBtn.setAllCaps(true);
            pauseBtn.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
            pauseBtn.setTextColor(ContextCompat.getColor(trigger.getContext(), R.color.k2go_teal));
            pauseBtn.setPadding(hp, vp, hp, vp);
            pauseBtn.setMinHeight(Math.round(48 * d));
            pauseBtn.setMinWidth(Math.round(48 * d));
            pauseBtn.setGravity(Gravity.CENTER);
            barLine.addView(pauseBtn);
        }

        final TextView cancelBtn = new TextView(trigger.getContext());
        cancelBtn.setText(R.string.k2go_dash_cancel);
        cancelBtn.setAllCaps(true);
        cancelBtn.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
        cancelBtn.setTextColor(ContextCompat.getColor(trigger.getContext(), R.color.k2go_teal));
        cancelBtn.setPadding(hp, vp, hp, vp);
        cancelBtn.setMinHeight(Math.round(48 * d));
        cancelBtn.setMinWidth(Math.round(48 * d));
        cancelBtn.setGravity(Gravity.CENTER);
        barLine.addView(cancelBtn);
        progress.addView(barLine);

        parent.addView(progress, parent.indexOfChild(trigger) + 1);
        trigger.setEnabled(false);   // stays in place as an anchor; re-enabled when the update settles

        pauseBtn.setOnClickListener(v -> {
            if (u.isPaused()) u.resume(ctx);
            else u.pause(ctx);
        });
        cancelBtn.setOnClickListener(v -> {
            cancelBtn.setEnabled(false);
            u.cancel(ctx);
        });

        // Clear the session listener the moment this view leaves the window (sheet dismissed), so the
        // static session never keeps a destroyed Activity alive while a download runs on. Deterministic:
        // it does not wait for the next session event (a paused download emits none).
        final View.OnAttachStateChangeListener detach = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(@NonNull View v) {}
            @Override public void onViewDetachedFromWindow(@NonNull View v) { u.setListener(null); }
        };

        // sawSession distinguishes "the session has not begun yet" (the service's onStartCommand runs
        // after this first paint) from "the session was purged" (a real cancel). Without it the first
        // paint reads a fresh start as cancelled and tears the UI down before it starts (K2GO-503).
        final boolean[] sawSession = { false };
        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            if (!trigger.isAttachedToWindow()) { u.setListener(null); return; }
            final boolean running = u.isRunning();
            // hasFailed() BEFORE isComplete(): isComplete() is true for an all-FAILED session too
            // (FAILED is "not in progress"), so a failed run must be caught first.
            if (!running && u.hasFailed()) {
                terminal(u, trigger, parent, progress, detach, u.failedRes());
                return;
            }
            if (u.isComplete()) {
                terminal(u, trigger, parent, progress, detach,
                        u.lastWasUpToDate() ? u.upToDateRes() : u.doneRes());
                return;
            }
            if (!u.hasSession()) {
                if (sawSession[0]) {   // had a session, now gone: cancelled (purged)
                    terminal(u, trigger, parent, progress, detach, u.cancelledRes());
                } // else: not started yet, keep the indeterminate "checking" bar and wait
                return;
            }
            sawSession[0] = true;
            final boolean paused = u.isPaused();
            final int pct = u.percent();
            // "Checking for updates..." while the box stages/plans and no real progress has arrived
            // yet: the shared session starts at percent 0 and the box reports no bytes during staging,
            // so a bare "0%" would otherwise sit frozen. Any real byte flow (percent or speed) ends it.
            final boolean checking = pct <= 0 && (!u.supportsSpeedEta() || u.speed() <= 0);
            bar.setIndeterminate(checking);
            if (!checking && pct >= 0) bar.setProgressCompat(pct, true);
            if (u.supportsPauseResume()) pauseBtn.setText(paused ? R.string.k2go_dl_resume : R.string.k2go_dl_pause);
            // The end is a snackbar, which TalkBack reads on its own.
            ProgressSpeaker.report(trigger, JOB + u.titleRes(), label.getText(),
                    u.reconnectAttempt() > 0 ? trigger.getContext().getString(R.string.k2go_retrying)
                            : paused ? trigger.getContext().getString(R.string.k2go_dl_paused_notif) : null, pct, false);
            if (u.reconnectAttempt() > 0) {
                statusLine.setText(R.string.k2go_retrying);
            } else if (paused) {
                statusLine.setText(R.string.k2go_dl_paused);
            } else if (checking) {
                statusLine.setText(R.string.k2go_update_checking);   // never repeat the title label
            } else {
                statusLine.setText(statusText(trigger.getContext(), u, pct));
            }
        };

        ProgressSpeaker.forget(trigger, JOB + u.titleRes());   // an earlier run can end while this view is closed
        trigger.addOnAttachStateChangeListener(detach);
        // the session posts its updates to the main thread, so the listener runs on main: wire it directly.
        u.setListener(render[0]);
        if (!started) {
            // An earlier run that ended with no screen left its finished session: the first paint would read
            // it as this run's end. A new run starts clean.
            if (!u.isRunning() && (u.isComplete() || u.hasFailed())) u.finishSession();
            u.start(ctx);
        }
        main.post(render[0]);   // initial paint
    }

    /** "45%  3.2 MB/s  2 min 10 s left" for a byte transfer, or "45%  owner/name" for a git refresh. */
    private static String statusText(@NonNull Context ctx, @NonNull ContentUpdater u, int pct) {
        StringBuilder sb = new StringBuilder();
        sb.append(pct).append('%');
        if (u.supportsSpeedEta()) {
            long spd = u.speed();
            if (spd > 0) sb.append("  ·  ").append(ByteFormatter.toHuman(spd)).append("/s");
            long eta = u.etaSeconds();
            if (eta >= 0) sb.append("  ·  ").append(etaText(ctx, eta));
        } else {
            String detail = u.currentDetail();
            if (detail != null && !detail.isEmpty()) sb.append("  ·  ").append(detail);
        }
        return sb.toString();
    }

    /** Whole-job seconds remaining as a localized "N min M s left" / "M s left". */
    private static String etaText(@NonNull Context ctx, long seconds) {
        if (seconds < 0) return "";
        long m = seconds / 60, s = seconds % 60;
        return m > 0 ? ctx.getString(R.string.k2go_eta_min_sec, (int) m, (int) s)
                     : ctx.getString(R.string.k2go_eta_sec, (int) s);
    }

    private static void terminal(@NonNull ContentUpdater u, @NonNull View trigger, @NonNull ViewGroup parent,
                                 @NonNull View progress, @NonNull View.OnAttachStateChangeListener detach, int msgRes) {
        ProgressSpeaker.forget(trigger, JOB + u.titleRes());
        u.setListener(null);
        trigger.removeOnAttachStateChangeListener(detach);
        if (progress.getParent() == parent) parent.removeView(progress);
        trigger.setEnabled(true);
        if (trigger.isAttachedToWindow()) {
            Snackbars.make(trigger, trigger.getContext().getString(msgRes)).show();
        }
        u.finishSession();
    }
}
