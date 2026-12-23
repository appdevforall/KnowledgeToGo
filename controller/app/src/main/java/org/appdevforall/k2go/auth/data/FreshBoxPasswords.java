/*
 * ============================================================================
 * Name        : FreshBoxPasswords.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-671. The one owner of "set random passwords on a fresh box". App-scoped: it needs
 *               no screen, so the screensaver, a relaunch from the launcher or a process death does not
 *               stop it. InstallService arms it after a fresh install; IIABApplication starts it, so a
 *               job that a process death cut resumes at the next box start. The screen only shows the
 *               result. Use it on the main thread, except arm().
 *
 *               Lifecycle: the install sets the due services (FreshBoxStore). Only this class changes
 *               them: a service leaves when it confirmed, is not installed, has no admin account, has a
 *               password that the user set, rejects the stored password, or failed in
 *               MAX_FAILED_STARTS box starts. A process death in the middle of a change leaves the
 *               service due: at the next box start its status says whether the change got through.
 *               The app keeps no copy of a password.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.data;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;

import org.appdevforall.k2go.ServerState;
import org.appdevforall.k2go.ServerStateRepository;
import org.appdevforall.k2go.auth.domain.AuthServices;
import org.appdevforall.k2go.auth.domain.FreshBoxLedger;
import org.appdevforall.k2go.auth.domain.FreshBoxSecuring;
import org.appdevforall.k2go.auth.domain.PasswordRepository;
import org.appdevforall.k2go.auth.domain.PasswordState;
import org.appdevforall.k2go.auth.domain.SecurePasswordsUseCase;
import org.appdevforall.k2go.env.EnvironmentProgress;
import org.appdevforall.k2go.redesign.DashboardRebuildService;
import org.appdevforall.k2go.redesign.DashboardVersion;
import org.appdevforall.k2go.system.data.PlatformEvidence;
import org.appdevforall.k2go.system.data.PlatformProbe;
import org.appdevforall.k2go.system.domain.PlatformPresence;
import org.appdevforall.k2go.util.AppExecutors;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class FreshBoxPasswords {
    private static final String TAG = "K2Go-FreshBox";

    /** What a screen needs: does the job still work on a service in this box run (then the reminder
     *  waits), and the result that waits to be shown. A service that had its try in this run and waits
     *  for the next box start does not hold the reminder back. */
    public static final class Snapshot {
        public final boolean due;
        /** null when no result waits. */
        public final FreshBoxLedger.Outcome outcome;

        Snapshot(boolean due, FreshBoxLedger.Outcome outcome) {
            this.due = due;
            this.outcome = outcome;
        }
    }

    private static FreshBoxPasswords instance;

    @MainThread
    public static FreshBoxPasswords of(@NonNull Context ctx) {
        if (instance == null) instance = new FreshBoxPasswords(ctx.getApplicationContext());
        return instance;
    }

    /** A fresh install ended well: every service is due. Any thread; the write is done when it returns. */
    public static void arm(@NonNull Context ctx) {
        final Context app = ctx.getApplicationContext();
        new FreshBoxStore(app).save(FreshBoxLedger.armed(AuthServices.ALL));
        Log.i(TAG, "armed: " + AuthServices.ALL);
        new Handler(Looper.getMainLooper()).post(() -> of(app).rearm());
    }

    private final Context app;
    private final FreshBoxStore store;
    private final PasswordRepository repo = new PasswordRepositoryImpl();
    private final MutableLiveData<Snapshot> state = new MutableLiveData<>();
    private final Observer<ServerState> onServer = this::onServer;
    private FreshBoxLedger ledger;
    private boolean observing;
    /** A probe or a sign-in runs: nothing new starts. */
    private boolean busy;
    /** Elapsed realtime of the first "alive" of this box run; 0 before it. */
    private long boxUpAt;
    /** The environment launch of this box run (EnvironmentProgress.launches()). */
    private long runLaunch = -1L;
    private int probesDone;
    private long nextProbeAt;
    /** The services with no more tries in this box run. */
    private final Set<String> triedThisRun = new HashSet<>();
    /** The extra tries of a service, and the earliest time of its next one, in this box run. */
    private final Map<String, Integer> retries = new HashMap<>();
    private final Map<String, Long> retryAt = new HashMap<>();
    /** A new install starts a new generation: a late answer of the job before it is dropped. */
    private int generation;

    private FreshBoxPasswords(Context app) {
        this.app = app;
        this.store = new FreshBoxStore(app);
        this.ledger = store.load();
        publishState();
    }

    /** Called once at process start. A job that a process death cut goes on at the next box start. */
    @MainThread
    public void start() {
        if (ledger.due().isEmpty() || observing) return;
        observing = true;
        Log.i(TAG, "watching the box for: " + ledger.due());
        ServerStateRepository.get().state().observeForever(onServer);
    }

    public LiveData<Snapshot> state() { return state; }

    /** The screen showed the result. */
    @MainThread
    public void resultShown() {
        ledger.shown();
        store.save(ledger);
        publishState();
    }

    /** On the main thread, after arm(): written again here, so a late save of the job before it cannot
     *  win over the new install. */
    private void rearm() {
        ledger = FreshBoxLedger.armed(AuthServices.ALL);
        store.save(ledger);
        generation++;
        busy = false;
        boxUpAt = 0L;   // a new install: an answer of the box before it says nothing
        triedThisRun.clear();
        retries.clear();
        retryAt.clear();
        publishState();
        start();
    }

    private void onServer(ServerState s) {
        // A tick that says "down" is not a new box start: on a busy phone one liveness check can miss.
        // Only a new environment launch starts a new run (new answers, new probes, one more try each).
        if (s == null || !s.alive) return;
        final long now = SystemClock.elapsedRealtime();
        final long launch = EnvironmentProgress.launches();
        if (boxUpAt == 0L || launch != runLaunch) {
            runLaunch = launch;
            boxUpAt = now;
            probesDone = 0;
            nextProbeAt = now + FreshBoxSecuring.probeDelayMs(0);
            triedThisRun.clear();
            retries.clear();
            retryAt.clear();
            Log.i(TAG, "box up (launch " + launch + "), due: " + ledger.due());
            publishState();
        }
        if (busy) return;
        final List<String> open = openServices();
        if (open.isEmpty()) return;

        final List<String> ask = new ArrayList<>();
        final List<String> drop = new ArrayList<>();
        final List<String> unanswered = new ArrayList<>();
        boolean retryLater = false;
        for (String svc : open) {
            final Long at = retryAt.get(svc);
            if (at != null && now < at) { retryLater = true; continue; }
            switch (FreshBoxSecuring.onEvidence(PlatformEvidence.lastSince(AuthServices.homeEndpoint(svc), boxUpAt))) {
                case ASK:  ask.add(svc); break;
                case DROP: drop.add(svc); break;
                default:   unanswered.add(svc); break;
            }
        }
        if (!drop.isEmpty()) {
            for (String svc : drop) ledger.drop(svc);
            store.save(ledger);
            Log.i(TAG, "not installed: " + drop);
        }
        if (!FreshBoxSecuring.maySignIn(unanswered.isEmpty(), probesDone)) {
            if (now >= nextProbeAt) probe(unanswered);
            return;
        }
        if (ask.isEmpty()) {
            if (!retryLater) endOfRun();
            return;
        }
        // A dashboard update restarts dash-node: a change now could be cut in half. The next tick asks again.
        if (DashboardRebuildService.isRunning() || SecurePasswordsRequests.of(app).flow().isUpdating()) return;
        busy = true;
        final int gen = generation;
        AppExecutors.get().io().execute(() -> {
            final boolean below = SecurePasswordsUseCase.next(DashboardVersion.installed(app),
                    SecurePasswordsUseCase.minimum()) == SecurePasswordsUseCase.Step.UPDATE_FIRST;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (gen != generation) return;
                if (below) {
                    // K2GO-658: no change on an old dashboard; the reminder explains, and the user decides.
                    Log.i(TAG, "dash-node below the minimum: the reminder speaks");
                    ledger = FreshBoxLedger.armed(new ArrayList<>());
                    store.save(ledger);
                    busy = false;
                    endOfRun();
                    return;
                }
                signIn(ask, 0, gen);
            });
        });
    }

    /** The probe that Home uses, for the services with no answer in this box run. One at a time; the
     *  answers land in PlatformEvidence and the next tick reads them. */
    private void probe(List<String> services) {
        busy = true;
        final int n = probesDone + 1;
        final int gen = generation;
        AppExecutors.get().io().execute(() -> {
            final List<String> said = new ArrayList<>();
            for (String svc : services) said.add(svc + "=" + PlatformProbe.probe(AuthServices.homeEndpoint(svc)));
            new Handler(Looper.getMainLooper()).post(() -> {
                if (gen != generation) return;
                busy = false;
                probesDone = n;
                final long wait = FreshBoxSecuring.probeDelayMs(n);
                nextProbeAt = wait < 0 ? Long.MAX_VALUE : SystemClock.elapsedRealtime() + wait;
                Log.i(TAG, "probe " + n + "/" + FreshBoxSecuring.MAX_PROBES + ": " + said);
            });
        });
    }

    /** One service at a time: one status call, then one change when it is on the factory password. */
    private void signIn(List<String> services, int i, int gen) {
        if (gen != generation) return;
        if (i >= services.size()) {
            busy = false;
            endOfRun();
            return;
        }
        final String svc = services.get(i);
        triedThisRun.add(svc);
        repo.status(svc, new PasswordRepository.Callback<PasswordState>() {
            @Override public void onResult(PasswordState s) { afterStatus(services, i, svc, s, gen); }
            @Override public void onFailure(PasswordRepository.Failure f) { afterStatus(services, i, svc, null, gen); }
        });
    }

    private void afterStatus(List<String> services, int i, String svc, PasswordState s, int gen) {
        if (gen != generation) return;
        final FreshBoxSecuring.Step step = FreshBoxSecuring.onStatus(s);
        Log.i(TAG, svc + " status -> " + step);
        switch (step) {
            case RANDOMIZE:
                repo.randomize(svc, new PasswordRepository.Callback<PasswordRepository.RandomizeResult>() {
                    @Override public void onResult(PasswordRepository.RandomizeResult r) {
                        if (gen != generation) return;
                        Log.i(TAG, svc + " change verified=" + r.verified);
                        if (r.verified) ledger.confirm(svc);
                        else if (!tryLater(svc)) ledger.fail(svc);
                        store.save(ledger);
                        signIn(services, i + 1, gen);
                    }
                    @Override public void onFailure(PasswordRepository.Failure f) {
                        if (gen != generation) return;
                        Log.i(TAG, svc + " change failed: " + f);
                        if (!tryLater(svc)) ledger.fail(svc);
                        store.save(ledger);
                        signIn(services, i + 1, gen);
                    }
                });
                return;
            case CONFIRMED:  ledger.confirm(svc); break;
            case MISMATCH:   ledger.mismatch(svc); break;
            case NOT_NOW:    if (!tryLater(svc)) ledger.fail(svc); break;
            default:         ledger.drop(svc); break;   // SAFE, NO_ACCOUNT
        }
        store.save(ledger);
        signIn(services, i + 1, gen);
    }

    /** One more try of a service later in this box run: its status then says whether a change that
     *  did not confirm got through. False when it has no more tries. */
    private boolean tryLater(String svc) {
        final int n = retries.containsKey(svc) ? retries.get(svc) : 0;
        final long wait = FreshBoxSecuring.retryDelayMs(n);
        if (wait < 0) return false;
        retries.put(svc, n + 1);
        retryAt.put(svc, SystemClock.elapsedRealtime() + wait);
        triedThisRun.remove(svc);
        Log.i(TAG, svc + " not confirmed: try " + (n + 1) + "/" + FreshBoxSecuring.MAX_RETRIES
                + " in " + (wait / 1000) + " s");
        return true;
    }

    /** The due services that still have a try in this box run. */
    private List<String> openServices() {
        final List<String> open = new ArrayList<>();
        for (String svc : ledger.due()) if (!triedThisRun.contains(svc)) open.add(svc);
        return open;
    }

    /** No due service waits for an answer in this box run: show the result, and stop when nothing is due. */
    private void endOfRun() {
        if (!openServices().isEmpty()) { publishState(); return; }
        if (ledger.hasResult() && !ledger.published()) {
            ledger.publish();
            store.save(ledger);
            Log.i(TAG, "result: confirmed=" + ledger.confirmed() + " failed=" + ledger.failed()
                    + " mismatch=" + ledger.mismatch() + ", still due=" + ledger.due());
        }
        if (ledger.due().isEmpty() && observing) {
            observing = false;
            ServerStateRepository.get().state().removeObserver(onServer);
            Log.i(TAG, "done");
        }
        publishState();
    }

    private void publishState() {
        state.setValue(new Snapshot(!openServices().isEmpty(), ledger.outcome()));
    }
}
