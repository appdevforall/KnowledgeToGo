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

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LifecycleOwner;

import com.google.android.material.progressindicator.LinearProgressIndicator;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.auth.data.SecurePasswordsRequests;
import org.appdevforall.k2go.install.presentation.EtaText;
import org.appdevforall.k2go.ui.K2GoText;

public final class UpdateWaitBar {
    private UpdateWaitBar() {}

    /** Adds the bar to {@code list}. {@code service}: show it only while this service waits; null: any. */
    public static void add(@NonNull LinearLayout list, @NonNull LifecycleOwner owner, @Nullable String service) {
        final Context ctx = list.getContext();
        final int dp8 = Math.round(8 * ctx.getResources().getDisplayMetrics().density);
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.GONE);
        final LinearProgressIndicator bar = new LinearProgressIndicator(ctx);
        bar.setIndeterminate(true);
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);   // the caption says the same
        box.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        final TextView caption = K2GoText.label(ctx, "", R.color.k2go_muted);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = dp8;
        box.addView(caption, clp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp8;
        list.addView(box, lp);

        final SecurePasswordsRequests requests = SecurePasswordsRequests.of(ctx);
        requests.waiting().observe(owner, w -> box.setVisibility(
                w != null && (service == null || w.contains(service)) ? View.VISIBLE : View.GONE));
        requests.progress().observe(owner, p -> {
            final boolean known = p != null && p.percent >= 0;
            if (known == bar.isIndeterminate()) {
                bar.setVisibility(View.INVISIBLE);   // Material refuses a change of mode on a bar in view
                bar.setIndeterminate(!known);
                bar.setVisibility(View.VISIBLE);
            }
            if (known) bar.setProgressCompat(p.percent, true);
            caption.setText(known ? EtaText.percentAndEta(ctx, p.percent, p.etaSeconds) : "");
        });
    }
}
