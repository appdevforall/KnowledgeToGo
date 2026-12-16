/*
 * ============================================================================
 * Name        : SecurePasswordsFlow.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-658. Sets random passwords one service at a time and keeps the one request that
 *               waits for a dashboard update. After the update it reads the version again and goes on
 *               only when the box now meets the minimum. Pure JVM: the repository and the listener are
 *               ports. The request lives in memory only: if the process dies, the service that still has
 *               its factory password is the record, and the reminder shows it at the next start.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.domain;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.appdevforall.k2go.dependency.domain.DashNodeVersion;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class SecurePasswordsFlow {

    /** Who asked: the reminder button on Home, or the screen of one service. */
    public enum Origin { RESOLVE, SCREEN }

    /** SECURED: the calls ran (see the outcome). NOT_REACHED: the update ended but the version is still below the minimum. */
    public enum Kind { SECURED, NOT_REACHED }

    public static final class Finished {
        public final Origin origin;
        public final Kind kind;
        public final List<String> services;
        @Nullable public final SecureOutcome outcome;

        Finished(Origin origin, Kind kind, List<String> services, @Nullable SecureOutcome outcome) {
            this.origin = origin;
            this.kind = kind;
            this.services = Collections.unmodifiableList(new ArrayList<>(services));
            this.outcome = outcome;
        }
    }

    public interface Listener {
        void onUpdating(@NonNull Origin origin, @NonNull List<String> services);
        /** {@code finished} is null when the update ended with no result (error or cancelled): back to idle. */
        void onFinished(@Nullable Finished finished);
    }

    public interface Done { void onDone(@NonNull SecureOutcome outcome); }

    private final PasswordRepository repo;
    private final Listener listener;
    private final int[] min;
    @Nullable private Origin pendingOrigin;
    @Nullable private List<String> pending;

    public SecurePasswordsFlow(PasswordRepository repo, Listener listener, int[] min) {
        this.repo = repo;
        this.listener = listener;
        this.min = min;
    }

    public boolean isUpdating() { return pending != null; }

    /** Randomizes each service in order (one at a time, to respect each service's own lock) and reports
     *  which ones confirmed. A failure does not stop the rest. Callbacks run on the main thread. */
    public void randomize(@NonNull List<String> services, @NonNull Done done) {
        step(new ArrayList<>(services), 0, new ArrayList<>(), new ArrayList<>(), done);
    }

    private void step(List<String> services, int i, List<String> ok, List<String> bad, Done done) {
        if (i >= services.size()) { done.onDone(new SecureOutcome(ok, bad)); return; }
        final String service = services.get(i);
        repo.randomize(service, new PasswordRepository.Callback<PasswordRepository.RandomizeResult>() {
            @Override public void onResult(PasswordRepository.RandomizeResult r) {
                (r.verified ? ok : bad).add(service);
                step(services, i + 1, ok, bad, done);
            }
            @Override public void onFailure(PasswordRepository.Failure f) {
                bad.add(service);
                step(services, i + 1, ok, bad, done);
            }
        });
    }

    /** Randomizes now and reports the result to the listener. */
    public void secureNow(@NonNull Origin origin, @NonNull List<String> services) {
        randomize(services, outcome -> listener.onFinished(new Finished(origin, Kind.SECURED, services, outcome)));
    }

    /** The update started (or an update that was already running is joined). The services wait for its end. */
    public void updateStarted(@NonNull Origin origin, @NonNull List<String> services) {
        if (pending == null) {
            pending = new ArrayList<>();
            pendingOrigin = origin;
        }
        for (String s : services) if (!pending.contains(s)) pending.add(s);
        listener.onUpdating(pendingOrigin, new ArrayList<>(pending));
    }

    /** The update ended. {@code installedNow} is read again from the box files: "done" can come with
     *  the old version when the source sync was incomplete. */
    public void updateEnded(boolean done, @Nullable String installedNow) {
        if (pending == null) return;
        final List<String> services = pending;
        final Origin origin = pendingOrigin;
        pending = null;
        pendingOrigin = null;
        if (!done) { listener.onFinished(null); return; }
        if (!DashNodeVersion.atLeast(installedNow, min)) {
            listener.onFinished(new Finished(origin, Kind.NOT_REACHED, services, null));
            return;
        }
        secureNow(origin, services);
    }
}
