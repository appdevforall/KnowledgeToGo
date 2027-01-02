/*
 * ============================================================================
 * Name        : DashboardUpdateBar.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-668. The view of a dashboard update that a job waits for: an optional line, a bar, and
 *               the percent with the time left. It keeps no state and calculates nothing: the caller says when
 *               it shows and gives the numbers of DashboardRebuildService. The password wait (K2GO-658,
 *               UpdateWaitBar) and the module install wait (K2GO-668, ModuleWaitBar) use it.
 * ============================================================================
 */
package org.appdevforall.k2go.liveupdate.presentation;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import com.google.android.material.progressindicator.LinearProgressIndicator;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.a11y.presentation.ProgressSpeaker;
import org.appdevforall.k2go.install.presentation.EtaText;
import org.appdevforall.k2go.ui.K2GoText;

public final class DashboardUpdateBar {
    private static final String JOB = "dashboard";

    private final LinearLayout box;
    private final LinearProgressIndicator bar;
    private final TextView caption;

    private DashboardUpdateBar(LinearLayout box, LinearProgressIndicator bar, TextView caption) {
        this.box = box;
        this.bar = bar;
        this.caption = caption;
    }

    /** Adds the bar, hidden, at the end of {@code parent}. {@code message}: a line above the bar, or 0. */
    @NonNull
    public static DashboardUpdateBar addTo(@NonNull ViewGroup parent, @StringRes int message) {
        final Context ctx = parent.getContext();
        final int dp8 = Math.round(8 * ctx.getResources().getDisplayMetrics().density);
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.GONE);
        if (message != 0) {
            final TextView line = K2GoText.label(ctx, ctx.getString(message), R.color.k2go_ink);
            box.addView(line, new LinearLayout.LayoutParams(-1, -2));
        }
        final LinearProgressIndicator bar = new LinearProgressIndicator(ctx);
        bar.setIndeterminate(true);
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);   // the caption says the same
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        if (message != 0) blp.topMargin = dp8;
        box.addView(bar, blp);
        final TextView caption = K2GoText.label(ctx, "", R.color.k2go_muted);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = dp8;
        box.addView(caption, clp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp8;
        parent.addView(box, lp);
        return new DashboardUpdateBar(box, bar, caption);
    }

    /** Shows or hides the bar. A hidden bar stops its spoken progress. */
    public void show(boolean shows) {
        box.setVisibility(shows ? View.VISIBLE : View.GONE);
        if (!shows) ProgressSpeaker.forget(box, JOB);
    }

    /** The numbers of the update: {@code percent} -1 = not known yet (the bar moves with no value). */
    public void progress(int percent, long etaSeconds) {
        final Context ctx = box.getContext();
        final boolean known = percent >= 0;
        bar.setIndeterminate(!known);
        if (known) bar.setProgressCompat(percent, true);
        if (box.getVisibility() == View.VISIBLE) {
            ProgressSpeaker.report(box, JOB, ctx.getString(R.string.k2go_dash_rebuilding), null,
                    known ? percent : -1, false);
        }
        caption.setText(known ? EtaText.percentAndEta(ctx, percent, etaSeconds) : "");
    }
}
