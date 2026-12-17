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

import org.appdevforall.k2go.dependency.domain.DashNodeVersion;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class SecurePasswordsFlow {

    /** SECURED: the calls ran (see the outcome); this can also follow a failed update, on a box that was
     *  already new enough. NOT_REACHED: the update ended but the version is still below the minimum.
     *  UPDATE_FAILED: the update failed or was cancelled, and the box is below the minimum or still busy. */
    public enum Kind { SECURED, NOT_REACHED, UPDATE_FAILED }

    public static final class Finished {
        public final Kind kind;
        /** null unless {@link Kind#SECURED}. */
        public final SecureOutcome outcome;

        Finished(Kind kind, SecureOutcome outcome) {
            this.kind = kind;
            this.outcome = outcome;
        }
    }

    /** The wait for an update, start to end. Each wait ends with one {@link #onFinished}. */
    public interface Listener {
        void onWaiting(List<String> services);
        void onFinished(Finished finished);
    }

    public interface Done { void onDone(SecureOutcome outcome); }

    private final PasswordRepository repo;
    private final Listener listener;
    private final int[] min;
    private List<String> pending;

    public SecurePasswordsFlow(PasswordRepository repo, Listener listener, int[] min) {
        this.repo = repo;
        this.listener = listener;
        this.min = min;
    }

    public boolean isUpdating() { return pending != null; }

    /** Randomizes each service in order (one at a time, to respect each service's own lock) and reports
     *  which ones confirmed. A failure does not stop the rest. Callbacks run on the main thread. */
    public void randomize(List<String> services, Done done) {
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

    /** The update started (or an update that was already running is joined). The services wait for its end. */
    public void updateStarted(List<String> services) {
        if (pending == null) pending = new ArrayList<>();
        for (String s : services) if (!pending.contains(s)) pending.add(s);
        listener.onWaiting(Collections.unmodifiableList(new ArrayList<>(pending)));
    }

    /** The update ended. {@code installedNow} is read again from the box files: "done" can come with
     *  the old version when the source sync was incomplete. */
    public void updateEnded(boolean done, String installedNow) {
        if (pending == null) return;
        final List<String> services = pending;
        pending = null;
        if (DashNodeVersion.atLeast(installedNow, min)) {
            // Also after a failed update: a box that was new enough before it can still do the work.
            randomize(services, outcome -> listener.onFinished(new Finished(Kind.SECURED, outcome)));
        } else {
            listener.onFinished(new Finished(done ? Kind.NOT_REACHED : Kind.UPDATE_FAILED, null));
        }
    }
}
