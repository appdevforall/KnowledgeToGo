/*
 * ============================================================================
 * Name        : SecurePasswords.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-658. The entry point of "set random passwords" for the reminder button and the service
 *               screen. It reads the installed dash-node version (no network), and either sets the passwords
 *               or updates the dashboard first, behind the existing consent gate. After the update, the
 *               SecurePasswordsRequests goes on by itself.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.presentation;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentActivity;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.auth.data.SecurePasswordsRequests;
import org.appdevforall.k2go.auth.domain.SecurePasswordsUseCase;
import org.appdevforall.k2go.dependency.domain.DashNodeRequirement;
import org.appdevforall.k2go.redesign.DashboardRebuild;
import org.appdevforall.k2go.redesign.DashboardRebuildService;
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

    /** {@code below} is true when the box needs a dashboard update before it can set random passwords. */
    public interface Answer { void onAnswer(boolean below); }

    /** The one place that asks "is this box too old?". The installed version is a file read, so it runs off
     *  the main thread; the answer comes on it, and only while the screen lives. */
    public static void belowMinimum(@NonNull FragmentActivity act, @NonNull Answer answer) {
        AppExecutors.get().io().execute(() -> {
            final boolean below = SecurePasswordsUseCase.next(DashboardVersion.installed(act.getApplicationContext()),
                    SecurePasswordsUseCase.minimum()) == SecurePasswordsUseCase.Step.UPDATE_FIRST;
            act.runOnUiThread(() -> {
                if (!act.isFinishing() && !act.isDestroyed()) answer.onAnswer(below);
            });
        });
    }

    public static void request(@NonNull FragmentActivity act, @NonNull View anchor, @NonNull List<String> services,
                               @NonNull Immediate immediate, @NonNull Waiting waiting) {
        final SecurePasswordsRequests requests = SecurePasswordsRequests.of(act);
        final List<String> asked = new ArrayList<>(services);
        belowMinimum(act, below -> {
            final List<String> already = requests.waiting().getValue();   // also while it sets them after the update
            if (already != null && already.containsAll(asked)) { waiting.run(); return; }
            // An update that runs (for a password or from the dashboard card) restarts dash-node: a change
            // now could be cut in half. Wait for its end.
            if (requests.flow().isUpdating() || DashboardRebuildService.isRunning()) {
                requests.flow().updateStarted(asked);
                waiting.run();
                return;
            }
            if (!below) { immediate.run(asked); return; }
            final String label = DashNodeRequirement.minLabel(DashNodeRequirement.RANDOM_PASSWORDS);
            DashboardRebuild.startForFeature(act, anchor,
                    act.getString(R.string.k2go_auth_update_offline_msg_fmt, label),
                    act.getString(R.string.k2go_auth_update_metered_msg),
                    () -> { requests.flow().updateStarted(asked); waiting.run(); });
        });
    }
}
