/*
 * ============================================================================
 * Name        : UpdateWaitBar.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-658. The progress of the dashboard update that a password request waits for: a bar
 *               with the percent and the time left, for the Authentication list and for the screen of one
 *               service. It shows only while the request waits. The numbers come from
 *               DashboardRebuildService, the same as on the Dashboard card; this view calculates nothing.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.presentation;

import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LifecycleOwner;

import org.appdevforall.k2go.auth.data.SecurePasswordsRequests;
import org.appdevforall.k2go.liveupdate.presentation.DashboardUpdateBar;

public final class UpdateWaitBar {
    private UpdateWaitBar() {}

    /** Adds the bar to {@code list}. {@code service}: show it only while this service waits; null: any. */
    public static void add(@NonNull LinearLayout list, @NonNull LifecycleOwner owner, @Nullable String service) {
        final DashboardUpdateBar bar = DashboardUpdateBar.addTo(list, 0);   // K2GO-668: the shared view
        final SecurePasswordsRequests requests = SecurePasswordsRequests.of(list.getContext());
        requests.waiting().observe(owner, w -> bar.show(w != null && (service == null || w.contains(service))));
        requests.progress().observe(owner, p -> {
            if (p == null) bar.progress(-1, -1L); else bar.progress(p.percent, p.etaSeconds);
        });
    }
}
