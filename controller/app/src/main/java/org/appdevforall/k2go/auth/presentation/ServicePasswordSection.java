/*
 * ============================================================================
 * Name        : ServicePasswordSection.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-552. Settings > Authentication > <service>: the live state, "Change password",
 *               "Repair" (only while the service rejects the stored password) and "Reset to the
 *               factory password". The box does the work (dash-node sockets/passwords.ts); this view
 *               only renders ServicePasswordViewModel.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.presentation;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.button.MaterialButton;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.auth.data.CredentialsClient;
import org.appdevforall.k2go.auth.data.SecurePasswordsRequests;
import org.appdevforall.k2go.auth.domain.PasswordRule;
import org.appdevforall.k2go.auth.domain.PasswordState;
import org.appdevforall.k2go.dependency.domain.DashNodeRequirement;
import org.appdevforall.k2go.ui.K2GoInputs;
import org.appdevforall.k2go.ui.K2GoText;
import org.appdevforall.k2go.ui.dialog.BrandDialog;

public final class ServicePasswordSection {
    private ServicePasswordSection() {}

    private static int dp(Context c, int v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    private static LinearLayout.LayoutParams top(Context c, int marginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, marginDp);
        return lp;
    }

    private static MaterialButton filledButton(Context ctx, int textRes) {
        MaterialButton b = new MaterialButton(
                new android.view.ContextThemeWrapper(ctx, R.style.ThemeOverlay_K2Go_Button_Filled), null);
        b.setText(ctx.getString(textRes));
        return b;
    }

    private static void enable(View v, boolean on) {
        v.setEnabled(on);
        v.setAlpha(on ? 1f : 0.5f);
    }

    public static void build(@NonNull Fragment host, @NonNull LinearLayout list, @NonNull String service) {
        final Context ctx = host.requireContext();
        final ServicePasswordViewModel vm = new ViewModelProvider(host,
                new ServicePasswordViewModel.Factory(service))
                .get("password:" + service, ServicePasswordViewModel.class);

        final TextView user = K2GoText.body(ctx, "", R.color.k2go_ink);
        list.addView(user, top(ctx, 16));
        final TextView state = K2GoText.body(ctx, ctx.getString(R.string.k2go_auth_pw_checking), R.color.k2go_muted);
        list.addView(state, top(ctx, 8));

        final TextView updateNote = K2GoText.label(ctx, "", R.color.k2go_muted);
        updateNote.setVisibility(View.GONE);   // K2GO-658: on an old box: it updates first, then that it is updating
        androidx.core.view.ViewCompat.setAccessibilityLiveRegion(updateNote,
                androidx.core.view.ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        list.addView(updateNote, top(ctx, 16));
        UpdateWaitBar.add(list, host.getViewLifecycleOwner(), service);

        // Password (K2GO-649): set a strong random password, and view/copy it only when the box
        // generated it and the stored copy signs in now. The box never returns a user-typed password
        // or an out-of-sync value; this view only reflects what the box allows.
        final MaterialButton randomizeBtn = filledButton(ctx, R.string.k2go_auth_pw_randomize);
        list.addView(randomizeBtn, top(ctx, 16));
        final int linkPad = dp(ctx, 12);   // 48dp touch target with the label's line height
        final TextView viewLink = K2GoText.label(ctx, ctx.getString(R.string.k2go_auth_pw_view), R.color.k2go_teal);
        viewLink.setClickable(true);
        viewLink.setGravity(Gravity.CENTER);
        viewLink.setPadding(0, linkPad, 0, linkPad);
        viewLink.setVisibility(View.GONE);
        list.addView(viewLink, top(ctx, 8));
        final TextView pwValue = K2GoText.body(ctx, "", R.color.k2go_ink);
        pwValue.setTypeface(Typeface.MONOSPACE);
        pwValue.setTextIsSelectable(true);
        pwValue.setVisibility(View.GONE);
        list.addView(pwValue, top(ctx, 8));
        final TextView copyLink = K2GoText.label(ctx, ctx.getString(R.string.k2go_auth_pw_copy), R.color.k2go_teal);
        copyLink.setClickable(true);
        copyLink.setGravity(Gravity.CENTER);
        copyLink.setPadding(0, linkPad, 0, linkPad);
        copyLink.setVisibility(View.GONE);
        list.addView(copyLink, top(ctx, 4));

        // K2GO-658: below the minimum dash-node the button stays on and updates the dashboard first.
        final FragmentActivity act = host.requireActivity();
        final SecurePasswordsRequests secure = SecurePasswordsRequests.of(act);
        final boolean[] belowMin = {false};
        final boolean[] waiting = {false};
        final Runnable[] redraw = {null};
        final Runnable readVersion = () -> SecurePasswords.belowMinimum(act, below -> {
            belowMin[0] = below;
            if (host.isAdded() && redraw[0] != null) redraw[0].run();
        });
        readVersion.run();
        randomizeBtn.setOnClickListener(v -> {
            enable(randomizeBtn, false);   // one press, one prompt; then its state decides again
            randomizeBtn.postDelayed(() -> { if (host.isAdded() && redraw[0] != null) redraw[0].run(); }, 1000);
            SecurePasswords.request(act, randomizeBtn, java.util.Collections.singletonList(service),
                    now -> vm.randomize(), () -> { });
        });
        viewLink.setOnClickListener(v -> {
            ServicePasswordViewModel.UiState s = vm.ui().getValue();
            if (s != null && s.revealed != null) vm.hide(); else vm.reveal();
        });
        copyLink.setOnClickListener(v -> {
            ServicePasswordViewModel.UiState s = vm.ui().getValue();
            if (s == null || s.revealed == null) return;
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return;
            cm.setPrimaryClip(ClipData.newPlainText("password", s.revealed));
            Toast.makeText(ctx, R.string.k2go_auth_pw_copied, Toast.LENGTH_SHORT).show();
        });

        // Repair: only while the service rejects the stored password; then it is the only way forward,
        // so it comes before "Change password" (which needs a working stored password).
        final LinearLayout repair = new LinearLayout(ctx);
        repair.setOrientation(LinearLayout.VERTICAL);
        repair.setVisibility(View.GONE);
        list.addView(repair, top(ctx, 24));
        repair.addView(K2GoText.sectionLabel(ctx, ctx.getString(R.string.k2go_auth_pw_repair_title)));
        repair.addView(K2GoText.label(ctx, ctx.getString(R.string.k2go_auth_pw_repair_hint), R.color.k2go_muted), top(ctx, 8));
        repair.addView(K2GoInputs.fieldLabel(ctx, ctx.getString(R.string.k2go_auth_password), ""));
        final EditText repairPw = K2GoInputs.passwordInput(ctx);
        repair.addView(repairPw);
        final MaterialButton repairSave = filledButton(ctx, R.string.k2go_auth_save);
        repair.addView(repairSave, top(ctx, 16));

        // Change password
        list.addView(K2GoText.sectionLabel(ctx, ctx.getString(R.string.k2go_auth_pw_change_title)), top(ctx, 24));
        list.addView(K2GoInputs.fieldLabel(ctx, ctx.getString(R.string.k2go_auth_pw_new), ""));
        final EditText newPw = K2GoInputs.passwordInput(ctx);
        list.addView(newPw);
        list.addView(K2GoInputs.fieldLabel(ctx, ctx.getString(R.string.k2go_auth_pw_confirm), ""));
        final EditText confirmPw = K2GoInputs.passwordInput(ctx);
        list.addView(confirmPw);
        // Live checks, as on a web sign-up form: each one shows a check mark when it is met. The
        // minimum length comes from the box in the status (one source); the box checks it again.
        final TextView ruleLength = K2GoText.label(ctx, "", R.color.k2go_muted);
        ruleLength.setVisibility(View.GONE);
        list.addView(ruleLength, top(ctx, 8));
        final TextView ruleKinds = K2GoText.label(ctx, "", R.color.k2go_muted);
        ruleKinds.setVisibility(View.GONE);
        list.addView(ruleKinds, top(ctx, 4));
        final TextView ruleSame = K2GoText.label(ctx, "", R.color.k2go_muted);
        list.addView(ruleSame, top(ctx, 4));
        final MaterialButton change = filledButton(ctx, R.string.k2go_auth_pw_change_button);
        list.addView(change, top(ctx, 16));
        final int[] minLength = {0};
        final boolean[] letterAndDigit = {false};
        final boolean[] canChange = {false};   // from the service state; the checks come on top
        final Runnable checkRules = () -> {
            String pw = newPw.getText().toString();
            boolean longOk = PasswordRule.longEnough(pw, minLength[0]);
            boolean kindsOk = !letterAndDigit[0] || PasswordRule.hasLetterAndDigit(pw);
            boolean sameOk = PasswordRule.same(pw, confirmPw.getText().toString());
            if (minLength[0] > 0) {
                mark(ctx, ruleLength, longOk, ctx.getResources().getQuantityString(
                        R.plurals.k2go_auth_pw_rule_length, minLength[0], minLength[0]));
                ruleLength.setVisibility(View.VISIBLE);
            }
            if (letterAndDigit[0]) {
                mark(ctx, ruleKinds, kindsOk, ctx.getString(R.string.k2go_auth_pw_rule_kinds));
                ruleKinds.setVisibility(View.VISIBLE);
            }
            mark(ctx, ruleSame, sameOk, ctx.getString(R.string.k2go_auth_pw_rule_match));
            enable(change, canChange[0] && longOk && kindsOk && sameOk);
        };
        TextWatcher onType = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int n) { }
            @Override public void onTextChanged(CharSequence c, int a, int b, int n) { }
            @Override public void afterTextChanged(Editable e) { checkRules.run(); }
        };
        newPw.addTextChangedListener(onType);
        confirmPw.addTextChangedListener(onType);

        final TextView result = K2GoText.label(ctx, "", R.color.k2go_muted);
        result.setVisibility(View.GONE);
        androidx.core.view.ViewCompat.setAccessibilityLiveRegion(result,
                androidx.core.view.ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        list.addView(result, top(ctx, 12));

        final TextView reset = K2GoText.label(ctx, ctx.getString(R.string.k2go_auth_pw_reset), R.color.k2go_teal);
        reset.setClickable(true);
        reset.setGravity(Gravity.CENTER);
        int p12 = dp(ctx, 12);
        reset.setPadding(0, p12, 0, p12);   // 48dp touch target with the label's line height
        list.addView(reset, top(ctx, 16));

        change.setOnClickListener(v -> vm.change(newPw.getText().toString(), confirmPw.getText().toString()));
        repairSave.setOnClickListener(v -> vm.repair(user.getTag() instanceof String ? (String) user.getTag() : "",
                repairPw.getText().toString()));
        reset.setOnClickListener(v -> new BrandDialog(ctx)
                .setTitle(R.string.k2go_auth_pw_reset_title)
                .setMessage(R.string.k2go_auth_pw_reset_msg)
                .setDestructive(R.string.k2go_auth_pw_reset_confirm, vm::reset)
                .setNegative(R.string.k2go_cancel, null)
                .show());

        CredentialsClient.describe(service, new CredentialsClient.DescribeCb() {
            @Override public void onOk(String username, String password, boolean isDefault) {
                if (!host.isAdded()) return;
                user.setText(boldValue(ctx.getString(R.string.k2go_auth_pw_user, username), username));
                user.setTag(username);   // the repair keeps the stored username
                ServicePasswordViewModel.UiState now = vm.ui().getValue();
                enable(repairSave, !waiting[0] && now != null && !now.busy);
            }
            @Override public void onErr() {
                // Repair needs the stored username; without it the button stays off, so say why.
                if (host.isAdded()) user.setText(ctx.getString(R.string.k2go_auth_load_failed));
            }
        });

        final ServicePasswordViewModel.UiState[] lastUi = {null};
        final java.util.function.Consumer<ServicePasswordViewModel.UiState> draw = ui -> {
            lastUi[0] = ui;
            PasswordState s = ui.state;
            if (s != null) renderState(ctx, state, s);
            // No status route on a box before 1.6.4: the line below says why, not "is the service running?"
            state.setVisibility(s == null && !ui.busy && belowMin[0] ? View.GONE : View.VISIBLE);
            // Over the button, so it is in view: the result line is below the forms.
            updateNote.setVisibility(waiting[0] || belowMin[0] ? View.VISIBLE : View.GONE);   // first: a hidden live region does not speak
            say(updateNote, waiting[0] ? ctx.getString(R.string.k2go_auth_update_running)
                    : ctx.getString(R.string.k2go_auth_update_needed_fmt,
                            DashNodeRequirement.minLabel(DashNodeRequirement.RANDOM_PASSWORDS)));
            updateNote.setTextColor(ContextCompat.getColor(ctx, waiting[0] ? R.color.k2go_teal : R.color.k2go_muted));
            boolean mismatch = s != null && s.sync == PasswordState.Sync.MISMATCH;
            boolean reachable = s != null && s.sync != PasswordState.Sync.UNREACHABLE;
            // No admin account in the service: nothing to change, repair or reset; all gray.
            boolean noAccount = s != null && s.sync == PasswordState.Sync.NO_ACCOUNT;
            repair.setVisibility(mismatch ? View.VISIBLE : View.GONE);
            // While the service waits, its password is about to change: no other change until then.
            canChange[0] = !waiting[0] && !ui.busy && reachable && !mismatch && !noAccount;
            if (s != null) { minLength[0] = s.minLength; letterAndDigit[0] = s.letterAndDigit; }
            checkRules.run();
            enable(newPw, !noAccount);
            enable(confirmPw, !noAccount);
            enable(repairSave, !waiting[0] && !ui.busy && user.getTag() != null);
            enable(reset, !waiting[0] && !ui.busy && reachable && !noAccount);
            // Password controls (K2GO-649): randomize is available whenever the service can take a set;
            // view/copy appear only when the box says the stored password is shown-able (generated and
            // in sync) or a value is already shown.
            boolean revealable = s != null && s.revealable();
            boolean shown = ui.revealed != null;
            enable(randomizeBtn, !waiting[0] && !ui.busy && !noAccount && (reachable || (s == null && belowMin[0])));
            viewLink.setVisibility((revealable || shown) ? View.VISIBLE : View.GONE);
            viewLink.setText(ctx.getString(shown ? R.string.k2go_auth_pw_hide : R.string.k2go_auth_pw_view));
            enable(viewLink, !ui.busy);
            pwValue.setVisibility(shown ? View.VISIBLE : View.GONE);
            pwValue.setText(shown ? ui.revealed : "");
            copyLink.setVisibility(shown ? View.VISIBLE : View.GONE);
            enable(copyLink, !ui.busy);
            if (waiting[0] || (belowMin[0] && s == null && ui.result == ServicePasswordViewModel.Result.LOAD_FAILED)) {
                result.setVisibility(View.GONE);
            } else {
                renderResult(ctx, result, ui);
            }
            if (!ui.busy && (ui.result == ServicePasswordViewModel.Result.CHANGED
                    || ui.result == ServicePasswordViewModel.Result.CHANGED_UNVERIFIED)) {
                newPw.setText("");
                confirmPw.setText("");
            }
            if (!ui.busy && (ui.result == ServicePasswordViewModel.Result.REPAIRED
                    || ui.result == ServicePasswordViewModel.Result.REPAIRED_UNVERIFIED)) repairPw.setText("");
        };
        redraw[0] = () -> { if (lastUi[0] != null) draw.accept(lastUi[0]); };
        vm.ui().observe(host.getViewLifecycleOwner(), draw::accept);

        // K2GO-658: while this service waits for the dashboard update, say so. When the wait ends, read the
        // state from the box again; LibraryActivity says what happened.
        secure.waiting().observe(host.getViewLifecycleOwner(), w -> {
            boolean now = w != null && w.contains(service);
            if (now == waiting[0]) return;
            waiting[0] = now;
            if (now) redraw[0].run(); else { readVersion.run(); vm.load(); }
        });
    }

    /** For a live region: the same text again would make TalkBack repeat it. */
    private static void say(TextView v, String text) {
        if (!text.contentEquals(v.getText())) v.setText(text);
    }

    /** The text with its value in bold ("User: **Admin**"). The value is found in the translated text,
     *  so the word order of each language stays. */
    private static CharSequence boldValue(String text, String value) {
        int at = text.lastIndexOf(value);
        if (at < 0 || value.isEmpty()) return text;
        android.text.SpannableString s = new android.text.SpannableString(text);
        s.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at, at + value.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    /** A live check: a check mark in the ok colour when it is met, an empty circle when not yet. */
    private static void mark(Context ctx, TextView v, boolean met, String text) {
        v.setText((met ? "\u2713  " : "\u25cb  ") + text);
        v.setTextColor(ContextCompat.getColor(ctx, met ? R.color.k2go_ok_ink : R.color.k2go_muted));
    }

    private static void renderState(Context ctx, TextView v, PasswordState s) {
        int text;
        int color;
        if (s.sync == PasswordState.Sync.MISMATCH) {
            text = R.string.k2go_auth_pw_state_mismatch; color = R.color.k2go_clay;
        } else if (s.sync == PasswordState.Sync.NO_ACCOUNT) {
            text = R.string.k2go_auth_pw_state_no_account; color = R.color.k2go_muted;
        } else if (s.sync == PasswordState.Sync.UNREACHABLE) {
            text = R.string.k2go_auth_pw_state_unreachable; color = R.color.k2go_muted;
        } else if (s.usesFactoryPassword()) {
            text = R.string.k2go_auth_pw_state_factory; color = R.color.k2go_clay;
        } else {
            text = R.string.k2go_auth_pw_state_ok; color = R.color.k2go_leaf;
        }
        v.setText(ctx.getString(text));
        v.setTextColor(ContextCompat.getColor(ctx, color));
    }

    private static void renderResult(Context ctx, TextView v, ServicePasswordViewModel.UiState ui) {
        int text = 0;
        boolean bad = true;
        switch (ui.result) {
            case CHANGED: text = R.string.k2go_auth_pw_changed; bad = false; break;
            case CHANGED_UNVERIFIED: text = R.string.k2go_auth_pw_changed_unverified; bad = false; break;
            case RESET_DONE: text = R.string.k2go_auth_pw_reset_done; bad = false; break;
            case RESET_UNVERIFIED: text = R.string.k2go_auth_pw_changed_unverified; bad = false; break;
            case RANDOMIZED: text = R.string.k2go_auth_pw_randomized; bad = false; break;
            case RANDOMIZED_UNVERIFIED: text = R.string.k2go_auth_pw_changed_unverified; bad = false; break;
            case NOT_GENERATED: text = R.string.k2go_auth_pw_not_generated; break;
            case REPAIRED: text = R.string.k2go_auth_verified; bad = false; break;
            case REPAIRED_UNVERIFIED: text = R.string.k2go_auth_pw_changed_unverified; bad = false; break;
            case NOT_SAME: text = R.string.k2go_auth_pw_not_same; break;
            case WEAK_PASSWORD: text = R.string.k2go_auth_pw_weak; break;
            case MISMATCH: text = R.string.k2go_auth_pw_err_mismatch; break;
            case BUSY: text = R.string.k2go_auth_pw_err_busy; break;
            case UNREACHABLE: text = R.string.k2go_auth_pw_err_unreachable; break;
            case REJECTED: text = R.string.k2go_auth_bad; break;
            case FAILED: text = R.string.k2go_auth_pw_err_failed; break;
            case LOAD_FAILED: text = R.string.k2go_auth_load_failed; break;
            default: break;
        }
        if (ui.busy && ui.state != null) { text = R.string.k2go_auth_pw_working; bad = false; }
        if (text == 0) { v.setVisibility(View.GONE); return; }
        say(v, ctx.getString(text));
        v.setTextColor(ContextCompat.getColor(ctx, bad ? R.color.k2go_clay : R.color.k2go_teal));
        v.setVisibility(View.VISIBLE);
    }
}
