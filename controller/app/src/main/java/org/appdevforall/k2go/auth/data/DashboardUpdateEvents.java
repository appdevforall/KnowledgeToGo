/*
 * ============================================================================
 * Name        : DashboardUpdateEvents.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-658. Tells the secure-passwords flow when a dashboard update ends. It listens to the
 *               one signal that DashboardRebuildService already sends and reads the installed version
 *               again from the box files. It keeps no state of its own.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.data;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import org.appdevforall.k2go.redesign.DashboardRebuildService;
import org.appdevforall.k2go.redesign.DashboardVersion;
import org.appdevforall.k2go.util.AppExecutors;

public final class DashboardUpdateEvents {

    public interface Ended { void onEnded(boolean done, String installedNow); }

    private final Context app;
    private final BroadcastReceiver receiver;

    public DashboardUpdateEvents(@NonNull Context ctx, @NonNull Ended ended) {
        this.app = ctx.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        this.receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                final String state = i.getStringExtra(DashboardRebuildService.EXTRA_STATE);
                if (DashboardRebuildService.STATE_RUNNING.equals(state)) return;
                final boolean done = DashboardRebuildService.STATE_DONE.equals(state);
                AppExecutors.get().io().execute(() -> {
                    final String v = DashboardVersion.installed(app);
                    main.post(() -> ended.onEnded(done, v));
                });
            }
        };
        ContextCompat.registerReceiver(app, receiver, new IntentFilter(DashboardRebuildService.ACTION_STATE),
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    public void close() { app.unregisterReceiver(receiver); }
}
