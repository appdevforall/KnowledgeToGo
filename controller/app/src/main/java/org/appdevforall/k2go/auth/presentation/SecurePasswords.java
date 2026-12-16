/*
 * ============================================================================
 * Name        : SecurePasswords.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-658. The entry point of "set random passwords" for the reminder button and the service
 *               screen. It reads the installed dash-node version (no network), and either sets the passwords
 *               or updates the dashboard first, behind the existing consent gate. After the update, the
 *               SecurePasswordsViewModel goes on by itself.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.presentation;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentActivity;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.auth.domain.SecurePasswordsFlow;
import org.appdevforall.k2go.auth.domain.SecurePasswordsUseCase;
import org.appdevforall.k2go.dependency.domain.DashNodeRequirement;
import org.appdevforall.k2go.redesign.DashboardRebuild;
import org.appdevforall.k2go.redesign.DashboardVersion;
import org.appdevforall.k2go.util.AppExecutors;

import java.util.ArrayList;
import java.util.List;

public final class SecurePasswords {
    private SecurePasswords() {}

    /** What to do when the box is new enough: set the passwords now. */
    public interface Immediate { void run(@NonNull List<String> services); }

    /** The request waits for a dashboard update (started now, or joined). Runs once per press. */
    public interface Waiting { void run(); }

    /** The installed version is a file read, so it runs off the main thread. */
    public static void request(@NonNull FragmentActivity act, @NonNull View anchor,
                               @NonNull SecurePasswordsFlow.Origin origin, @NonNull List<String> services,
                               @NonNull Immediate immediate, @NonNull Waiting waiting) {
        final SecurePasswordsViewModel vm = SecurePasswordsViewModel.of(act);
        final List<String> asked = new ArrayList<>(services);
        AppExecutors.get().io().execute(() -> {
            final String installed = DashboardVersion.installed(act.getApplicationContext());
            act.runOnUiThread(() -> {
                if (act.isFinishing() || act.isDestroyed()) return;
                if (vm.flow().isUpdating()) { vm.flow().updateStarted(origin, asked); waiting.run(); return; }   // join the running one
                if (SecurePasswordsUseCase.next(installed, SecurePasswordsUseCase.minimum())
                        == SecurePasswordsUseCase.Step.RANDOMIZE) {
                    immediate.run(asked);
                    return;
                }
                final String label = DashNodeRequirement.minLabel(DashNodeRequirement.RANDOM_PASSWORDS);
                DashboardRebuild.startForFeature(act, anchor,
                        act.getString(R.string.k2go_auth_update_offline_msg_fmt, label),
                        act.getString(R.string.k2go_auth_update_metered_msg),
                        () -> { vm.flow().updateStarted(origin, asked); waiting.run(); });
            });
        });
    }
}
