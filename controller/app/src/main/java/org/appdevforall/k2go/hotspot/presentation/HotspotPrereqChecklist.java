/*
 * ============================================================================
 * Name        : HotspotPrereqChecklist.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-641. The one hotspot precondition checklist, shared by the three share screens
 *               (Connect, Clone, Content Exchange Share). It lists each system toggle the hotspot
 *               needs that is off now (Wi-Fi, Location services) with an Enable button that opens the
 *               right Settings surface. The two LiveDatas turn each row green the instant its toggle
 *               comes on; when all are green the window closes on its own and the screen starts the
 *               hotspot on resume. A red "Back to Library" button and system Back always exit, so the
 *               user is never trapped. Replaces WifiOffPrompt. See ADR-K2GO-641.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.presentation;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.Observer;

import com.google.android.material.button.MaterialButton;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.hotspot.LocationModeLiveData;
import org.appdevforall.k2go.hotspot.WifiStateLiveData;
import org.appdevforall.k2go.hotspot.data.HotspotPrereqReader;
import org.appdevforall.k2go.hotspot.domain.HotspotPrereq;
import org.appdevforall.k2go.ui.K2GoText;
import org.appdevforall.k2go.ui.dialog.BrandDialog;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** K2GO-641: the one precondition checklist, shared by every share screen. */
public final class HotspotPrereqChecklist {

    /** Show the all-green state this long before the window closes itself. */
    private static final long ALL_GREEN_DISMISS_MS = 1500L;

    private HotspotPrereqChecklist() {}

    /**
     * Build and show the checklist. One row per toggle that is off now; each row's Enable button opens
     * the right Settings surface, and the row turns green on its own when the toggle comes on. The
     * window is cancelable: the red "Back to Library" button, system Back and a tap outside all run
     * {@code onBackToLibrary}. When every row is green it closes itself; the screen re-attempts the
     * hotspot on its next resume. Returns the handle so the caller can dismiss it in onDestroyView.
     */
    public static BrandDialog.Handle show(Fragment f, Runnable onBackToLibrary) {
        final Context ctx = f.requireContext();
        final float density = ctx.getResources().getDisplayMetrics().density;
        final List<HotspotPrereq> rows = HotspotPrereqReader.missing(ctx);

        final LinearLayout column = new LinearLayout(ctx);
        column.setOrientation(LinearLayout.VERTICAL);

        final Map<HotspotPrereq, ImageView> icons = new EnumMap<>(HotspotPrereq.class);
        final Map<HotspotPrereq, View> enables = new EnumMap<>(HotspotPrereq.class);

        for (final HotspotPrereq prereq : rows) {
            final LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(density, 8), 0, dp(density, 8));

            final ImageView icon = new ImageView(ctx);
            final LinearLayout.LayoutParams iconLp =
                    new LinearLayout.LayoutParams(dp(density, 24), dp(density, 24));
            iconLp.setMarginEnd(dp(density, 16));
            icon.setLayoutParams(iconLp);

            final TextView label = K2GoText.body(ctx, ctx.getString(labelFor(prereq)), R.color.text_primary);
            label.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            final MaterialButton enable = new MaterialButton(
                    ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
            enable.setText(R.string.k2go_hotspot_prereq_enable);
            enable.setMinHeight(dp(density, 48));
            enable.setMinimumHeight(dp(density, 48));
            enable.setOnClickListener(v -> openSetting(f, prereq));

            row.addView(icon);
            row.addView(label);
            row.addView(enable);
            column.addView(row);

            icons.put(prereq, icon);
            enables.put(prereq, enable);
        }

        final BrandDialog.Handle handle = new BrandDialog(ctx)
                .setTitle(R.string.k2go_hotspot_prereq_title)
                .setMessage(R.string.k2go_hotspot_prereq_subtitle)
                .setContentView(column)
                .setDestructive(R.string.k2go_hotspot_back_to_library, onBackToLibrary::run)
                .setCancelable(true)
                .setOnCancel(onBackToLibrary::run)
                .show();

        final Handler main = new Handler(Looper.getMainLooper());
        // Hold the all-green state briefly, then close. The screen starts the hotspot on resume.
        final Runnable dismissTask = () -> {
            if (handle.getDialog().isShowing()) {
                handle.dismiss();
            }
        };
        final Runnable refresh = () -> {
            boolean allMet = true;
            for (HotspotPrereq prereq : rows) {
                final boolean met = HotspotPrereqReader.isMet(ctx, prereq);
                final ImageView icon = icons.get(prereq);
                final View enable = enables.get(prereq);
                if (icon != null) {
                    icon.setImageResource(met ? R.drawable.ic_check_circle : R.drawable.ic_radio_off);
                    icon.setColorFilter(ContextCompat.getColor(ctx,
                            met ? R.color.status_success : R.color.text_secondary));
                }
                if (enable != null) {
                    enable.setVisibility(met ? View.GONE : View.VISIBLE);
                }
                if (!met) {
                    allMet = false;
                }
            }
            // Re-arm from the last all-green moment; a toggle flipped back off cancels the pending close.
            main.removeCallbacks(dismissTask);
            if (allMet) {
                main.postDelayed(dismissTask, ALL_GREEN_DISMISS_MS);
            }
        };
        refresh.run();   // initial paint

        final LifecycleOwner owner = f.getViewLifecycleOwner();
        final Observer<Long> tick = t -> refresh.run();
        final WifiStateLiveData wifiLive = new WifiStateLiveData(ctx);
        final LocationModeLiveData locationLive = new LocationModeLiveData(ctx);
        wifiLive.observe(owner, tick);
        locationLive.observe(owner, tick);
        // Stop observing (which unregisters the receivers) and cancel the pending close the instant the
        // dialog goes away by any route (all-green, Back to Library, system Back, onDestroyView), so a
        // screen that re-shows the checklist does not stack observers and receivers.
        handle.getDialog().setOnDismissListener(d -> {
            main.removeCallbacks(dismissTask);
            wifiLive.removeObserver(tick);
            locationLive.removeObserver(tick);
        });

        return handle;
    }

    private static int labelFor(HotspotPrereq prereq) {
        return prereq == HotspotPrereq.WIFI
                ? R.string.k2go_hotspot_prereq_wifi
                : R.string.k2go_hotspot_prereq_location;
    }

    /** Open the Settings surface for one toggle. Wi-Fi uses the floating panel on API 29+. */
    private static void openSetting(Fragment f, HotspotPrereq prereq) {
        if (prereq == HotspotPrereq.WIFI) {
            if (Build.VERSION.SDK_INT >= 29) {
                if (startSafely(f, new Intent(Settings.Panel.ACTION_WIFI))) {
                    return;
                }
            }
            startSafely(f, new Intent(Settings.ACTION_WIFI_SETTINGS));
            return;
        }
        startSafely(f, new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
    }

    private static boolean startSafely(Fragment f, Intent intent) {
        try {
            f.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        }
    }

    private static int dp(float density, int value) {
        return Math.round(value * density);
    }
}
