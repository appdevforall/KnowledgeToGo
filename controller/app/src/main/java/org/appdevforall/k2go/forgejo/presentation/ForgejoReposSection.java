/*
 * ============================================================================
 * Name        : ForgejoReposSection.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-422 / K2GO-671. The example-repos action of an installed Forgejo on the module
 *               detail screen: the wait for the box, then the action or the reason why there is none.
 * ============================================================================
 */
package org.appdevforall.k2go.forgejo.presentation;

import android.content.Intent;
import android.view.View;
import android.widget.Button;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.forgejo.data.ForgejoInstallPrefs;
import org.appdevforall.k2go.forgejo.domain.RepoOffer;
import org.appdevforall.k2go.networkpolicy.presentation.NetworkPolicyGate;
import org.appdevforall.k2go.redesign.SetupProgressActivity;

public final class ForgejoReposSection {

    /** A fast phone answers before this, so the wait does not flash on the screen. */
    private static final long SHOW_WAIT_AFTER_MS = 500;

    /** Shows why there is no action. */
    public interface Note { void show(@StringRes int textRes); }

    private ForgejoReposSection() {}

    /** Call on the main thread. {@code wait} and {@code action} start hidden. */
    public static void bind(@NonNull Fragment host, @NonNull View wait,
                            @NonNull Button action, @NonNull Note note) {
        if (host.getView() == null) return;   // the screen closed first
        final Runnable showWait = () -> wait.setVisibility(View.VISIBLE);
        final ForgejoReposViewModel vm = new ViewModelProvider(host).get(ForgejoReposViewModel.class);
        vm.ask();
        vm.offer().observe(host.getViewLifecycleOwner(), offer -> {
            wait.removeCallbacks(showWait);
            if (offer == null) {
                wait.postDelayed(showWait, SHOW_WAIT_AFTER_MS);
                return;
            }
            wait.setVisibility(View.GONE);
            show(host, action, note, offer);
        });
    }

    private static void show(Fragment host, Button action, Note note, @NonNull RepoOffer offer) {
        switch (offer) {
            case INSTALL:
                action.setText(R.string.k2go_forgejo_install_repos);
                action.setOnClickListener(v -> {
                    // Get More style: bank the seed, start the foreground service, and hand off to the
                    // tasks index, which tracks the running seed to completion (EXTRA_FORGEJO_SEED).
                    ForgejoInstallPrefs.bankSeed(host.requireContext(), true);
                    // force: this is an intentional re-seed; do not let a prior seed's leftover "done"
                    // status short-circuit it (K2GO-422).
                    ForgejoSeedService.start(host.requireContext(), true);
                    host.startActivity(new Intent(host.requireContext(), SetupProgressActivity.class)
                            .putExtra(SetupProgressActivity.EXTRA_FORGEJO_SEED, true));
                });
                action.setVisibility(View.VISIBLE);
                break;
            case UPDATE:
                action.setText(R.string.k2go_forgejo_update_repos);
                // Shared flow (gates + inline progress + result), also used by the module action sheet.
                action.setOnClickListener(v -> ForgejoRepoRefresh.start(host.requireActivity(), action));
                NetworkPolicyGate.markNeedsInternet(action);   // K2GO-588
                action.setVisibility(View.VISIBLE);
                break;
            case BLOCKED:
                note.show(R.string.k2go_forgejo_repos_blocked);
                break;
            case NO_ANSWER:
                note.show(R.string.k2go_auth_pw_err_unreachable);
                break;
            case NOT_SUPPORTED:
                break;
        }
    }
}
