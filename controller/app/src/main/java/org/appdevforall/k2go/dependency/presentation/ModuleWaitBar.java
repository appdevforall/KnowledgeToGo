/*
 * ============================================================================
 * Name        : ModuleWaitBar.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-668. The progress of the dashboard update that a module install waits for, on the
 *               module screen and on the install screen. It shows while the update runs and the install of
 *               this module waits for it (DashboardFirstWait, through DashNodeGate.installWaits). The numbers
 *               come from DashboardRebuildService; this view keeps no state.
 * ============================================================================
 */
package org.appdevforall.k2go.dependency.presentation;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.liveupdate.presentation.DashboardUpdateBar;
import org.appdevforall.k2go.redesign.DashboardRebuildService;

public final class ModuleWaitBar {
    private ModuleWaitBar() {}

    /** Adds the bar at the end of {@code parent}; it follows the update while {@code owner} is started. */
    public static void add(@NonNull ViewGroup parent, @NonNull LifecycleOwner owner, @NonNull String moduleKey) {
        final Context app = parent.getContext().getApplicationContext();
        final DashboardUpdateBar bar = DashboardUpdateBar.addTo(parent, R.string.k2go_dep_install_waits);
        final Runnable render = () -> {
            final boolean shows = DashboardRebuildService.isRunning() && DashNodeGate.installWaits(app, moduleKey);
            bar.show(shows);
            if (shows) bar.progress(DashboardRebuildService.lastPercent(), DashboardRebuildService.lastEtaSeconds());
        };
        final BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { render.run(); }
        };
        owner.getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override public void onStart(@NonNull LifecycleOwner o) {
                final IntentFilter filter = new IntentFilter(DashboardRebuildService.ACTION_STATE);
                filter.addAction(DashboardRebuildService.ACTION_PROGRESS);
                ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
                render.run();
            }

            @Override public void onStop(@NonNull LifecycleOwner o) { app.unregisterReceiver(receiver); }
        });
    }
}
