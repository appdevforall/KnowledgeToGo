/*
 * ============================================================================
 * Name        : AuthNoticeController.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-552. The start-up notice about the box admin passwords: a service that rejects
 *               the stored password (auto-login fails), or services that still take the public
 *               factory password. The rule lives in AuthNotice; the state comes live from the box.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.presentation;

import android.app.Activity;
import android.content.Context;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentActivity;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.auth.data.FactoryReminderStore;
import org.appdevforall.k2go.auth.data.PasswordRepositoryImpl;
import org.appdevforall.k2go.auth.data.SecurePasswordsRequests;
import org.appdevforall.k2go.auth.domain.AuthNotice;
import org.appdevforall.k2go.auth.domain.AuthServices;
import org.appdevforall.k2go.auth.domain.PasswordRepository;
import org.appdevforall.k2go.auth.domain.PasswordState;
import org.appdevforall.k2go.auth.domain.SecureOutcome;
import org.appdevforall.k2go.auth.domain.SecurePasswordsFlow;
import org.appdevforall.k2go.auth.domain.SecurePasswordsUseCase;
import org.appdevforall.k2go.dependency.domain.DashNodeRequirement;
import org.appdevforall.k2go.dashboard.presentation.DashUpdateFailureDialog;
import org.appdevforall.k2go.redesign.UpdateStatusCache;
import org.appdevforall.k2go.system.data.PlatformEvidence;
import org.appdevforall.k2go.system.data.PlatformProbe;
import org.appdevforall.k2go.system.domain.PlatformPresence;
import org.appdevforall.k2go.ui.K2GoText;
import org.appdevforall.k2go.ui.dialog.BrandDialog;
import org.appdevforall.k2go.util.AppExecutors;
import org.appdevforall.k2go.util.Snackbars;

import java.util.ArrayList;
import java.util.List;

public final class AuthNoticeController {
    private AuthNoticeController() {}


    /**
     * Checks the services and shows at most one notice. Call it when Home turns "Ready"
     * (LibraryActivity.onLibraryReady): the services answered their Home probes by then, so one
     * status call each is enough. A service that a probe found absent (the "Not installed" card,
     * PlatformEvidence) is not asked. No retries: each status call is a sign-in, and a failed one
     * counts toward Calibre-Web's lock (3 a minute, 40 a day).
     */
    public static void check(@NonNull FragmentActivity act, @NonNull Runnable openAuthentication) {
        // The user already asked for these: the app changes them when the dashboard update ends. Read before
        // and after the status calls: a wait that ends in between makes the answers old.
        final List<String> asked = new ArrayList<>(waitingNow(act));
        gatherStates(act, (states, unanswered) -> {
            asked.addAll(waitingNow(act));
            final List<PasswordState> open = new ArrayList<>();
            for (PasswordState st : states) if (!asked.contains(st.service)) open.add(st);
            show(act, AuthNotice.decide(open, new FactoryReminderStore(act).isOff()), openAuthentication);
        });
    }

    private static List<String> waitingNow(Context ctx) {
        final List<String> w = SecurePasswordsRequests.of(ctx).waiting().getValue();
        return w == null ? new ArrayList<>() : w;
    }

    /** K2GO-649. For a fresh box: set a random password for every service still on the factory
     *  default, then say so. K2GO-658: the box must be new enough (the version is read from its files),
     *  and the card "Your box is protected" shows only when every service CONFIRMED its new password.
     *  Below the minimum nothing is tried and the normal reminder shows. A box that is already off the
     *  factory default is left alone and no dialog is shown. Call it once, when the box first turns
     *  ready after its install (LibraryActivity). */
    public static void provisionRandomize(@NonNull FragmentActivity act, @NonNull Runnable openAuthentication) {
        gatherStates(act, (states, unanswered) -> {
            final List<String> factory = new ArrayList<>();
            for (PasswordState st : states) if (st.usesFactoryPassword()) factory.add(st.service);
            // Not tried, but not known to be safe either: the card must not cover them.
            final List<String> untried = new ArrayList<>(unanswered);
            untried.addAll(SecurePasswordsUseCase.notKnownSafe(states));
            // A service that rejects the stored password has its own notice, and the card must not cover it.
            final AuthNotice mismatch = AuthNotice.decide(states, true);
            if (factory.isEmpty() && untried.isEmpty()) {   // nothing to change
                show(act, mismatch, openAuthentication);
                return;
            }
            SecurePasswords.belowMinimum(act, below -> {
                if (below) {
                    // No press and no consent for an update: the reminder explains and the user decides.
                    show(act, AuthNotice.decide(states, new FactoryReminderStore(act).isOff()), openAuthentication);
                    return;
                }
                final ContextThemeWrapper ctx = new ContextThemeWrapper(act, R.style.Theme_K2Go);
                final BrandDialog.Handle working = factory.isEmpty() ? null : workingDialog(ctx);
                SecurePasswordsRequests.of(act).flow().randomize(factory, outcome -> {
                    if (act.isFinishing() || act.isDestroyed()) return;   // its dialog went with the window
                    if (working != null) working.dismiss();
                    final SecureOutcome all = outcome.withUnasked(untried);
                    if (all.allConfirmed() && mismatch.kind != AuthNotice.Kind.NONE) show(act, mismatch, openAuthentication);
                    else showSecureResult(act, ctx, all, openAuthentication, true);
                });
            });
        });
    }

    private static BrandDialog.Handle workingDialog(Context ctx) {
        return new BrandDialog(ctx)
                .setTitle(R.string.k2go_auth_resolve_working_title)
                .setMessage(R.string.k2go_auth_resolve_working_msg)
                .setCancelable(false)
                .show();
    }

    /** K2GO-658: the one place that tells the user what happened. The card says "protected" only when
     *  every service confirmed; else the failure message names the services that did not. */
    private static void showSecureResult(Activity act, Context ctx, SecureOutcome outcome,
                                         Runnable openAuthentication, boolean fromInstall) {
        if (outcome.allConfirmed()) {
            if (!fromInstall) { openAuthentication.run(); return; }   // the reminder button: show the new values
            new BrandDialog(ctx)
                    .setTitle(R.string.k2go_auth_provisioned_title)
                    .setMessage(R.string.k2go_auth_provisioned_msg)
                    .setPositive(R.string.k2go_auth_provisioned_ok, null)
                    .show();
            return;
        }
        new BrandDialog(ctx)
                .setTitle(R.string.k2go_auth_secure_failed_title)
                .setMessage(act.getString(R.string.k2go_auth_secure_failed_in_fmt, names(outcome.notConfirmed)))
                .setPositive(R.string.k2go_auth_notice_open, openAuthentication::run)
                .setNegative(R.string.k2go_auth_notice_close, null)
                .show();
    }

    private static String names(List<String> services) {
        List<String> names = new ArrayList<>();
        for (String s : services) names.add(AuthServices.productName(s));
        return TextUtils.join(", ", names);
    }

    /** K2GO-658: the end of a request that waited for a dashboard update (LibraryActivity observes the
     *  SecurePasswordsRequests for it). The services are secured by then, or the version still did not reach the minimum. */
    public static void showFinished(@NonNull FragmentActivity act, @NonNull SecurePasswordsFlow.Finished f,
                                    @NonNull Runnable openAuthentication) {
        if (act.isFinishing() || act.isDestroyed()) return;
        final ContextThemeWrapper ctx = new ContextThemeWrapper(act, R.style.Theme_K2Go);
        if (f.kind == SecurePasswordsFlow.Kind.NOT_REACHED) {
            new BrandDialog(ctx)
                    .setTitle(R.string.k2go_auth_secure_failed_title)
                    .setMessage(act.getString(R.string.k2go_auth_update_not_reached_fmt,
                            DashNodeRequirement.minLabel(DashNodeRequirement.RANDOM_PASSWORDS)))
                    .setPositive(R.string.k2go_auth_notice_open, openAuthentication::run)
                    .setNegative(R.string.k2go_auth_notice_close, null)
                    .show();
            return;
        }
        final View root = act.findViewById(android.R.id.content);
        if (f.kind == SecurePasswordsFlow.Kind.UPDATE_FAILED) {
            if (!UpdateStatusCache.pendingFailure(act)) {   // cancelled by the user
                Snackbars.make(root, R.string.k2go_auth_pw_err_failed).show();
                return;
            }
            DashUpdateFailureDialog.maybeShow(act);   // the reason, under the message about the passwords
            new BrandDialog(ctx)
                    .setTitle(R.string.k2go_auth_secure_failed_title)
                    .setMessage(R.string.k2go_auth_pw_err_failed)
                    .setNegative(R.string.k2go_auth_notice_close, null)
                    .show();
            return;
        }
        DashUpdateFailureDialog.maybeShow(act);   // the passwords are set, but the update can still have failed
        if (f.outcome.allConfirmed()) {
            // The press was minutes ago: say it, and do not take the user away from the screen in use.
            Snackbars.make(root, R.string.k2go_auth_pw_randomized)
                    .setAction(R.string.k2go_auth_notice_open, v -> openAuthentication.run()).show();
            return;
        }
        showSecureResult(act, ctx, f.outcome, openAuthentication, false);
    }

    private interface StatesReady { void onReady(@NonNull List<PasswordState> states, @NonNull List<String> unanswered); }

    /** Reads the live password state of every present service, then calls back once on the main
     *  thread. A service that a probe found absent is not asked. No retries: each status call is a
     *  sign-in, and a failed one counts toward Calibre-Web's lock (3 a minute, 40 a day). */
    private static void gatherStates(@NonNull Activity act, @NonNull StatesReady ready) {
        // A module hidden from Home has no card, so nobody asked yet if it is installed: ask now.
        AppExecutors.get().io().execute(() -> {
            for (String s : AuthServices.ALL) {
                if (PlatformEvidence.last(AuthServices.homeEndpoint(s)) == null) PlatformProbe.probe(AuthServices.homeEndpoint(s));
            }
            act.runOnUiThread(() -> { if (!act.isFinishing() && !act.isDestroyed()) askStates(act, ready); });
        });
    }

    private static void askStates(@NonNull Activity act, @NonNull StatesReady ready) {
        final List<String> asked = new ArrayList<>();
        for (String s : AuthServices.ALL) {
            if (PlatformEvidence.last(AuthServices.homeEndpoint(s)) != PlatformPresence.Evidence.ABSENT) asked.add(s);
        }
        if (asked.isEmpty()) return;
        final PasswordRepository repo = new PasswordRepositoryImpl();
        final PasswordState[] states = new PasswordState[asked.size()];   // fixed order
        final int[] pending = {asked.size()};
        for (int i = 0; i < asked.size(); i++) {
            final int slot = i;
            repo.status(asked.get(i), new PasswordRepository.Callback<PasswordState>() {
                @Override public void onResult(PasswordState s) { states[slot] = s; next(); }
                @Override public void onFailure(PasswordRepository.Failure f) { next(); }
                private void next() {   // callbacks run on the main thread, so the count needs no lock
                    if (--pending[0] > 0) return;
                    if (act.isFinishing() || act.isDestroyed()) return;
                    List<PasswordState> known = new ArrayList<>();
                    List<String> unanswered = new ArrayList<>();   // asked, but the status call failed
                    for (int k = 0; k < states.length; k++) {
                        if (states[k] != null) known.add(states[k]); else unanswered.add(asked.get(k));
                    }
                    ready.onReady(known, unanswered);
                }
            });
        }
    }

    private static void show(FragmentActivity act, AuthNotice notice, Runnable openAuthentication) {
        if (notice.kind == AuthNotice.Kind.NONE) return;
        ContextThemeWrapper ctx = new ContextThemeWrapper(act, R.style.Theme_K2Go);
        if (notice.kind == AuthNotice.Kind.MISMATCH) {
            String list = names(notice.services);
            new BrandDialog(ctx)
                    .setTitle(R.string.k2go_auth_notice_mismatch_title)
                    .setMessage(act.getString(R.string.k2go_auth_notice_mismatch_msg, list))
                    .setPositive(R.string.k2go_auth_notice_open, openAuthentication::run)
                    .setNegative(R.string.k2go_auth_notice_close, null)
                    .show();
            return;
        }
        SecurePasswords.belowMinimum(act, below -> showFactory(act, ctx, notice, below, openAuthentication));
    }

    /** K2GO-658: on a box below the minimum, the reminder says before the press that it updates the dashboard. */
    private static void showFactory(FragmentActivity act, Context ctx, AuthNotice notice, boolean below,
                                    Runnable openAuthentication) {
        final List<String> affected = new ArrayList<>(notice.services);
        final String risk = ctx.getString(R.string.k2go_auth_notice_factory_risk);
        final String lines = !below ? risk : risk + "\n\n" + ctx.getString(R.string.k2go_auth_update_needed_fmt,
                DashNodeRequirement.minLabel(DashNodeRequirement.RANDOM_PASSWORDS));
        new BrandDialog(ctx)
                .setTitle(R.string.k2go_auth_notice_factory_title)
                .setMessage(R.string.k2go_auth_notice_factory_lead)
                .setContentView(serviceList(ctx, notice.services, lines))
                // K2GO-649: one tap sets a strong random password for every affected service, then
                // opens Settings > Authentication so the user can view and copy the new values.
                .setPositive(R.string.k2go_auth_notice_resolve, () -> resolve(act, ctx, affected, openAuthentication))
                .setNeutral(R.string.k2go_auth_notice_never, () -> confirmStop(ctx, () -> { }, () -> { }))
                .setNeutralColor(R.color.k2go_warn_ink)   // allowed, but not advised
                .setNegative(R.string.k2go_auth_notice_close, null)
                .show();
    }

    /** K2GO-649. Sets a random password for every affected service in sequence behind a "working" dialog,
     *  then opens Settings so the user sees the new passwords. K2GO-658: below the minimum dash-node the
     *  dashboard is updated first (consent gate, background, Settings shows the wait) and the request goes
     *  on by itself at the end of the update; a service that did not confirm is named in a message. */
    private static void resolve(FragmentActivity act, Context ctx, List<String> services, Runnable openAuthentication) {
        final View anchor = act.findViewById(android.R.id.content);
        SecurePasswords.request(act, anchor, services, now -> {
            final BrandDialog.Handle working = workingDialog(ctx);
            SecurePasswordsRequests.of(act).flow().randomize(now, outcome -> {
                if (act.isFinishing() || act.isDestroyed()) return;   // its dialog went with the window
                working.dismiss();
                showSecureResult(act, ctx, outcome, openAuthentication, false);
            });
        }, openAuthentication::run);   // waiting for the update: Settings shows the wait
    }

    /**
     * The services as bullet items in two columns, each one its screen name over the product name in
     * parentheses ("Read a book" / "(Calibre-Web)"), then the risk line. Two columns keep a long list
     * short: the rows grow as N / 2.
     */
    private static View serviceList(Context ctx, List<String> services, String risk) {
        LinearLayout column = new LinearLayout(ctx);
        column.setOrientation(LinearLayout.VERTICAL);
        int gap = Math.round(8 * ctx.getResources().getDisplayMetrics().density);
        for (int i = 0; i < services.size(); i += 2) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < i + 2; j++) {
                View cell = j < services.size() ? serviceItem(ctx, services.get(j)) : new Space(ctx);   // Space measures 0 high; a View takes all the height it is offered
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (j > i) lp.setMarginStart(gap);
                row.addView(cell, lp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rlp.topMargin = gap;
            column.addView(row, rlp);
        }
        TextView riskView = K2GoText.label(ctx, risk, R.color.dash_text_secondary);   // as the dialog message
        riskView.setLineSpacing(4 * ctx.getResources().getDisplayMetrics().density, 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(12 * ctx.getResources().getDisplayMetrics().density);
        column.addView(riskView, lp);
        return column;
    }

    private static View serviceItem(Context ctx, String service) {
        LinearLayout item = new LinearLayout(ctx);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.addView(K2GoText.label(ctx, "•  ", R.color.k2go_ink));   // bullet
        LinearLayout text = new LinearLayout(ctx);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView name = K2GoText.label(ctx, ctx.getString(AuthScreenNames.of(service)), R.color.k2go_ink);
        name.setTypeface(name.getTypeface(), android.graphics.Typeface.BOLD);
        text.addView(name);
        text.addView(K2GoText.label(ctx, "(" + AuthServices.productName(service) + ")", R.color.k2go_muted));
        item.addView(text);
        return item;
    }

    /** Turning the reminder off always asks first, from the notice or from the Settings switch: the
     *  record that the risk was shown is the time of this choice. */
    public static void confirmStop(@NonNull Context ctx, @NonNull Runnable onStopped, @NonNull Runnable onKept) {
        new BrandDialog(ctx)
                .setTitle(R.string.k2go_auth_notice_never_title)
                .setMessage(R.string.k2go_auth_notice_never_msg)
                .setDestructive(R.string.k2go_auth_notice_never_confirm, () -> {
                    new FactoryReminderStore(ctx).turnOff(System.currentTimeMillis());
                    onStopped.run();
                })
                .setNegative(R.string.k2go_auth_notice_never_keep, onKept::run)
                .setOnCancel(onKept::run)
                .show();
    }
}
