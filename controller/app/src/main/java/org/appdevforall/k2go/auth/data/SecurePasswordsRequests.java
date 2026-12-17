/*
 * ============================================================================
 * Name        : SecurePasswordsRequests.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-658. The one owner of the request "set random passwords" that waits for a dashboard
 *               update. App-scoped like ModuleQueueRepository: the update runs in a foreground service
 *               and outlives every screen, so the request does too (Back, a swipe from Recents, rotation).
 *               It listens to the end signal that DashboardRebuildService already sends and reads the
 *               installed version again from the box files. Nothing is stored on disk: if the process
 *               dies, the service that still has its factory password is the record, and the reminder
 *               shows it at the next start. Use it on the main thread.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.data;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import org.appdevforall.k2go.auth.domain.SecurePasswordsFlow;
import org.appdevforall.k2go.auth.domain.SecurePasswordsUseCase;
import org.appdevforall.k2go.redesign.DashboardClient;
import org.appdevforall.k2go.redesign.DashboardRebuildService;
import org.appdevforall.k2go.redesign.DashboardVersion;
import org.appdevforall.k2go.util.AppExecutors;

import java.util.List;

public final class SecurePasswordsRequests implements SecurePasswordsFlow.Listener {

    /** The last numbers that DashboardRebuildService published; percent -1 = not known yet. */
    public static final class Progress {
        public final int percent;
        public final long etaSeconds;
        Progress(int percent, long etaSeconds) { this.percent = percent; this.etaSeconds = etaSeconds; }
    }

    private static SecurePasswordsRequests instance;

    @MainThread
    public static SecurePasswordsRequests of(@NonNull Context ctx) {
        if (instance == null) instance = new SecurePasswordsRequests(ctx.getApplicationContext());
        return instance;
    }

    private final MutableLiveData<List<String>> waiting = new MutableLiveData<>(null);
    private final MutableLiveData<SecurePasswordsFlow.Finished> finished = new MutableLiveData<>(null);
    private final MutableLiveData<Progress> progress = new MutableLiveData<>(null);
    private final SecurePasswordsFlow flow =
            new SecurePasswordsFlow(new PasswordRepositoryImpl(), this, SecurePasswordsUseCase.minimum());

    private SecurePasswordsRequests(Context app) {
        final Handler main = new Handler(Looper.getMainLooper());
        final IntentFilter filter = new IntentFilter(DashboardRebuildService.ACTION_STATE);
        filter.addAction(DashboardRebuildService.ACTION_PROGRESS);
        ContextCompat.registerReceiver(app, new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (DashboardRebuildService.ACTION_PROGRESS.equals(i.getAction())) {
                    if (flow.isUpdating()) progress.setValue(new Progress(
                            i.getIntExtra(DashboardRebuildService.EXTRA_PERCENT, -1),
                            i.getLongExtra(DashboardRebuildService.EXTRA_ETA_SECONDS, -1L)));
                    return;
                }
                final String state = i.getStringExtra(DashboardRebuildService.EXTRA_STATE);
                if (DashboardRebuildService.STATE_RUNNING.equals(state) || !flow.isUpdating()) return;
                final boolean done = DashboardRebuildService.STATE_DONE.equals(state);
                progress.setValue(null);   // the update is over; the passwords come next
                final Runnable end = () -> AppExecutors.get().io().execute(() -> {
                    final String version = DashboardVersion.installed(app);
                    main.post(() -> {
                        if (!DashboardRebuildService.isRunning()) flow.updateEnded(done, version);   // else the new run decides
                    });
                });
                if (done) { end.run(); return; }
                // The app stopped waiting, but the box can still rebuild and restart dash-node in the middle
                // of a password change. Only a box that says it is not busy may go on.
                DashboardClient.rebuildStatus(new DashboardClient.RebuildStatusCb() {
                    @Override public void onState(String box) {
                        if (DashboardRebuildService.isRunning()) return;   // a new run started: its end decides
                        if (DashboardRebuildService.STATE_RUNNING.equals(box)) flow.updateEnded(false, null);
                        else end.run();
                    }
                    @Override public void onErr(String message) {
                        if (!DashboardRebuildService.isRunning()) flow.updateEnded(false, null);
                    }
                });
            }
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    public SecurePasswordsFlow flow() { return flow; }

    /** The services that wait for a dashboard update, or null when nothing waits. A screen that shows a
     *  service reads its state from the box again when the wait ends. */
    public LiveData<List<String>> waiting() { return waiting; }

    /** The progress of the update that a request waits for, or null when there is nothing to show. */
    public LiveData<Progress> progress() { return progress; }

    /** The end of a wait, until LibraryActivity takes it ({@link #consumeFinished()}), so one place speaks. */
    public LiveData<SecurePasswordsFlow.Finished> finished() { return finished; }

    public void consumeFinished() { finished.setValue(null); }

    @Override public void onWaiting(List<String> services) { waiting.setValue(services); }

    @Override public void onFinished(SecurePasswordsFlow.Finished f) {
        waiting.setValue(null);
        progress.setValue(null);
        finished.setValue(f);
    }
}
