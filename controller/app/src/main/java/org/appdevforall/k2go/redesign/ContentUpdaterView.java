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
import org.appdevforall.k2go.delivery.data.OnlineConsent;
import org.appdevforall.k2go.install.presentation.EtaText;
import org.appdevforall.k2go.liveupdate.data.LiveUpdateBox;
import org.appdevforall.k2go.liveupdate.domain.UpdateSize;
import org.appdevforall.k2go.liveupdate.presentation.DashboardFirstWait;
import org.appdevforall.k2go.networkpolicy.data.NetworkCostAdmission;
import org.appdevforall.k2go.networkpolicy.presentation.NetworkPolicyGate;
import org.appdevforall.k2go.widget.LiveLogPanel;
import org.appdevforall.k2go.ui.K2GoText;
import org.appdevforall.k2go.util.AppExecutors;
import org.appdevforall.k2go.util.ByteFormatter;
import org.appdevforall.k2go.util.Snackbars;

public final class ContentUpdaterView {

    private static final String JOB = "update:";
    private static final String DASH_JOB = "update:dashboard-first";
    /** Tag of the card and of the step 1 block: one of each under a trigger, also after a second tap. */
    private static final String DASH_CARD = "k2go-682-card";
    /** K2GO-682: the size question, the size read and the failure card under a trigger. */
    private static final String SIZE_CARD = "k2go-682-size";
    private static final String SIZE_READ = "k2go-682-size-read";
    private static final String FAILED_CARD = "k2go-682-failed";
    /** The log panels keep the last lines only. */
    private static final int LOG_MAX_CHARS = 16_000;
    private static final long LOG_POLL_MS = 2_000L;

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
        if (showFailedEnd(act, trigger, u, wait.takeOutcome(u), null)) return;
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
                    startWithSize(act, trigger, u);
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
        final String label = DashNodeRequirement.minLabel(u.dashNodeRequirement());
        askInline(trigger, DASH_CARD, act.getString(R.string.k2go_live_update_needs_dash_fmt, label), () ->
            DashboardRebuild.startForFeature(act, trigger,
                    act.getString(R.string.k2go_live_update_offline_msg_fmt, label),
                    act.getString(R.string.k2go_live_update_metered_msg),
                    () -> {
                        if (!wait.waitFor(u, min)) { DashboardRebuild.blockedByUpdate(trigger); return; }
                        if (trigger.isAttachedToWindow()) showDashboardStep(act, trigger, u, wait);
                    }));
    }

    /** K2GO-682: a question in place under the trigger, with Not now and Continue (one card per tag). */
    private static void askInline(@NonNull View trigger, @NonNull String tag, @NonNull CharSequence message,
                                  @NonNull Runnable onContinue) {
        final ViewGroup parent = (ViewGroup) trigger.getParent();
        if (parent == null || parent.findViewWithTag(tag) != null) return;
        final Context c = trigger.getContext();
        final float d = c.getResources().getDisplayMetrics().density;
        final LinearLayout card = noticeCard(c, tag);
        final TextView msg = K2GoText.body(c, message, R.color.k2go_warn_ink);
        msg.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);   // TalkBack reads it when it shows
        card.addView(msg);
        final LinearLayout buttons = buttonRow(c);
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
            onContinue.run();
        });
    }

    /** The warning card of the inline questions and of a failure. */
    private static LinearLayout noticeCard(@NonNull Context c, @NonNull String tag) {
        final float d = c.getResources().getDisplayMetrics().density;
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
        card.setTag(tag);
        return card;
    }

    private static LinearLayout buttonRow(@NonNull Context c) {
        final LinearLayout buttons = new LinearLayout(c);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Math.round(4 * c.getResources().getDisplayMetrics().density);
        buttons.setLayoutParams(blp);
        return buttons;
    }

    /**
     * K2GO-682: on a metered network the box first gives the size of the update (GET /TYPE/size, before
     * any download), and the question shows it in place: "This update downloads about N MB." Continue is
     * for this update only; it grants no consent for the session. Up to date: the text says so, and nothing
     * downloads. Size not known (a box below dash-node 1.7.4, or no answer from the source): the usual
     * mobile data question. Keep offline, an unmetered network, or a module with no size: as before.
     */
    private static void startWithSize(@NonNull Activity act, @NonNull View trigger, @NonNull ContentUpdater u) {
        final String type = u.restType();
        if (type == null || !OnlineConsent.isEnabled(act) || NetworkCostAdmission.admitNow(act).link == null) {
            // Same metered gate as the dashboard update: the box downloads the content over the device network.
            NetworkPolicyGate.guardHeavyStart(act, () -> run(trigger, u, false, false));
            return;
        }
        final ViewGroup parent = (ViewGroup) trigger.getParent();
        if (parent == null || parent.findViewWithTag(SIZE_READ) != null || parent.findViewWithTag(SIZE_CARD) != null) return;
        final Context c = trigger.getContext();
        final float d = c.getResources().getDisplayMetrics().density;
        final TextView reading = mutedText(c);
        reading.setText(R.string.k2go_update_checking);
        reading.setTag(SIZE_READ);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        final int side = Math.round(20 * d);
        lp.leftMargin = side; lp.rightMargin = side; lp.topMargin = Math.round(8 * d);
        reading.setLayoutParams(lp);
        parent.addView(reading, parent.indexOfChild(trigger) + 1);
        trigger.setEnabled(false);
        final Handler main = new Handler(Looper.getMainLooper());
        AppExecutors.get().io().execute(() -> {
            final UpdateSize size = LiveUpdateBox.size(type);
            main.post(() -> {
                if (reading.getParent() == parent) parent.removeView(reading);
                trigger.setEnabled(true);
                if (!trigger.isAttachedToWindow() || act.isFinishing() || act.isDestroyed()) return;
                if (u.isRunning()) { run(trigger, u, true, false); return; }   // started from another screen meanwhile
                switch (size.ask()) {
                    case UP_TO_DATE:
                        Snackbars.make(trigger, c.getString(u.upToDateRes())).show();
                        return;
                    case SIZE:
                        askInline(trigger, SIZE_CARD,
                                c.getString(R.string.k2go_update_size_fmt, ByteFormatter.toHuman(size.bytes)),
                                () -> run(trigger, u, false, false));
                        return;
                    case NO_SIZE:
                    default:
                        NetworkPolicyGate.guardHeavyStart(act, () -> run(trigger, u, false, false));
                }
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
        final LiveLogPanel dashLog = logPanel(c);   // K2GO-682: the log of the dash-node update
        block.addView(dashLog);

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
        final CharSequence[] lastDashLog = {null};   // the service clears its log at the end: keep it for a failure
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
                final String text = DashboardRebuildService.lastLog();
                if (!text.isEmpty()) { lastDashLog[0] = tail(text); dashLog.setContent(lastDashLog[0]); }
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
                showFailedEnd(act, trigger, u, o, lastDashLog[0]);
            }
        };
        ProgressSpeaker.forget(trigger, DASH_JOB);
        trigger.addOnAttachStateChangeListener(detach);
        wait.setListener(render[0]);
        render[0].run();
    }

    /**
     * The end of a wait that ended with no content update, in place: the failure card with the log of the
     * dash-node update (when this screen saw it) and Retry, which runs the usual checks again. True when it
     * showed one.
     */
    private static boolean showFailedEnd(@NonNull Activity act, @NonNull View trigger, @NonNull ContentUpdater u,
                                         @Nullable DashboardFirstWait.Outcome o, @Nullable CharSequence log) {
        final Context c = trigger.getContext();
        final String msg;
        if (o == DashboardFirstWait.Outcome.STILL_BELOW) {
            msg = c.getString(R.string.k2go_live_update_still_below_fmt,
                    DashNodeRequirement.minLabel(u.dashNodeRequirement()));
        } else if (o == DashboardFirstWait.Outcome.NOT_UPDATED) {
            msg = c.getString(R.string.k2go_live_update_dash_failed);
        } else {
            return false;
        }
        failureCard(trigger, -1, msg, log, () -> mount(act, trigger, u));
        return true;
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
        final LiveLogPanel log = logPanel(trigger.getContext());   // K2GO-682: the log of the box job
        progress.addView(log);
        final JobLog jobLog = new JobLog(u, log);
        // A failure card of an earlier run goes: this run shows its own end.
        final View oldFailure = parent.findViewWithTag(FAILED_CARD);
        if (oldFailure != null) parent.removeView(oldFailure);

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
            @Override public void onViewDetachedFromWindow(@NonNull View v) { u.setListener(null); jobLog.stop(); }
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
                jobLog.stop();
                failed(u, trigger, parent, progress, detach, jobLog);
                return;
            }
            if (u.isComplete()) {
                jobLog.stop();
                terminal(u, trigger, parent, progress, detach,
                        u.lastWasUpToDate() ? u.upToDateRes() : u.doneRes());
                return;
            }
            if (!u.hasSession()) {
                if (sawSession[0]) {   // had a session, now gone: cancelled (purged)
                    jobLog.stop();
                    terminal(u, trigger, parent, progress, detach, u.cancelledRes());
                } // else: not started yet, keep the indeterminate "checking" bar and wait
                return;
            }
            sawSession[0] = true;
            jobLog.start();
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
        final long total = u.bytesTotal();
        if (total > 0) {   // K2GO-682: "120 MB of 214 MB", from the box job
            sb.append("  ·  ").append(ctx.getString(R.string.k2go_update_bytes_fmt,
                    ByteFormatter.toHuman(Math.min(u.bytesDone(), total)), ByteFormatter.toHuman(total)));
        }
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

    /**
     * K2GO-682: a failure stays in place: a card with the failure text, Retry and the log of the job, in
     * place of the progress block. Retry starts the update again (the box keeps the files that it already
     * has). A new run removes the card.
     */
    private static void failed(@NonNull ContentUpdater u, @NonNull View trigger, @NonNull ViewGroup parent,
                               @NonNull View progress, @NonNull View.OnAttachStateChangeListener detach,
                               @NonNull JobLog jobLog) {
        ProgressSpeaker.forget(trigger, JOB + u.titleRes());
        u.setListener(null);
        trigger.removeOnAttachStateChangeListener(detach);
        final int at = parent.indexOfChild(progress);
        if (progress.getParent() == parent) parent.removeView(progress);
        final JobLog.Rest rest = jobLog.rest();   // before finishSession: the job id goes with the session
        u.finishSession();
        trigger.setEnabled(true);
        if (!trigger.isAttachedToWindow()) return;
        final LiveLogPanel log = failureCard(trigger, at, trigger.getContext().getString(u.failedRes()),
                jobLog.text(), () -> run(trigger, u, false, false));
        rest.read(log);   // the last lines (the error) came after the last read
    }

    /**
     * K2GO-682: the failure card in place, at {@code at} (or under the trigger): the text, the log and
     * Retry. A new run, or Retry, removes it. Returns its log panel.
     */
    private static LiveLogPanel failureCard(@NonNull View trigger, int at, @NonNull CharSequence message,
                                            @Nullable CharSequence logText, @NonNull Runnable onRetry) {
        final ViewGroup parent = (ViewGroup) trigger.getParent();
        final Context c = trigger.getContext();
        final LiveLogPanel log = logPanel(c);
        if (parent == null || !trigger.isAttachedToWindow()) return log;
        final View old = parent.findViewWithTag(FAILED_CARD);
        if (old != null) parent.removeView(old);
        final LinearLayout card = noticeCard(c, FAILED_CARD);
        final TextView msg = K2GoText.body(c, message, R.color.k2go_warn_ink);
        msg.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);   // TalkBack reads the end
        card.addView(msg);
        if (logText != null && logText.length() > 0) log.setContent(logText);
        card.addView(log);
        final LinearLayout buttons = buttonRow(c);
        final MaterialButton retry = new MaterialButton(c);
        retry.setText(R.string.k2go_home_retry);
        buttons.addView(retry);
        card.addView(buttons);
        parent.addView(card, at >= 0 && at <= parent.getChildCount() ? at : parent.indexOfChild(trigger) + 1);
        retry.setOnClickListener(v -> {
            if (card.getParent() == parent) parent.removeView(card);
            onRetry.run();
        });
        return log;
    }

    private static LiveLogPanel logPanel(@NonNull Context c) {
        final LiveLogPanel p = new LiveLogPanel(c);
        p.setHideUntilContent(true);   // the "Show details" toggle shows when there is a log
        p.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return p;
    }

    /** The last part of a long log, so the panel stays small. */
    private static CharSequence tail(@NonNull CharSequence text) {
        if (text.length() <= LOG_MAX_CHARS) return text;
        final CharSequence cut = text.subSequence(text.length() - LOG_MAX_CHARS, text.length());
        final int nl = TextUtils.indexOf(cut, '\n');
        return nl >= 0 ? cut.subSequence(nl + 1, cut.length()) : cut;
    }

    /** K2GO-682: reads the log of the running box job into a panel, every 2 s, while the block shows.
     *  The box is the one source of the log (GET /TYPE/jobs/ID/log?since=); this keeps only what it shows. */
    private static final class JobLog {
        private final ContentUpdater u;
        private final LiveLogPanel panel;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final StringBuilder text = new StringBuilder();
        private String jobId;
        private int since;
        private boolean running, reading;

        JobLog(@NonNull ContentUpdater u, @NonNull LiveLogPanel panel) { this.u = u; this.panel = panel; }

        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!running) return;
                final String type = u.restType(), id = u.jobId();
                if (type != null && id != null && !reading) {
                    if (!id.equals(jobId)) { jobId = id; since = 0; text.setLength(0); }
                    reading = true;
                    final int from = since;
                    AppExecutors.get().io().execute(() -> {
                        final LiveUpdateBox.LogSlice slice = LiveUpdateBox.log(type, id, from);
                        main.post(() -> {
                            reading = false;
                            if (slice == null || !id.equals(jobId)) return;
                            since = slice.next;
                            if (slice.text.isEmpty()) return;
                            text.append(slice.text);
                            if (text.length() > LOG_MAX_CHARS) text.replace(0, text.length() - LOG_MAX_CHARS, "");
                            if (running) panel.setContent(tail(text));
                        });
                    });
                }
                main.postDelayed(this, LOG_POLL_MS);
            }
        };

        /** One more read after the end, from the last cursor, into a new panel (the failure card). */
        Rest rest() {
            final String type = u.restType(), id = jobId != null ? jobId : u.jobId();
            final int from = id != null && id.equals(jobId) ? since : 0;
            return new Rest(type, id, from, id != null && id.equals(jobId) ? text.toString() : "");
        }

        static final class Rest {
            private final String type, id, before;
            private final int from;
            Rest(String type, String id, int from, String before) {
                this.type = type; this.id = id; this.from = from; this.before = before;
            }
            void read(@NonNull LiveLogPanel target) {
                if (type == null || id == null) return;
                final Handler main = new Handler(Looper.getMainLooper());
                AppExecutors.get().io().execute(() -> {
                    final LiveUpdateBox.LogSlice slice = LiveUpdateBox.log(type, id, from);
                    if (slice == null || slice.text.isEmpty()) return;
                    main.post(() -> target.setContent(tail(before + slice.text)));
                });
            }
        }

        void start() { if (!running) { running = true; main.post(tick); } }
        void stop() { running = false; main.removeCallbacks(tick); }
        CharSequence text() { return tail(text); }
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
