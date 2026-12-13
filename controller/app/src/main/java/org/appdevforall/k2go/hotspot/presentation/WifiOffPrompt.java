/*
 * ============================================================================
 * Name        : WifiOffPrompt.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-641. The shared "Wi-Fi is off" prompt for the three share screens (Connect,
 *               Clone, Content Exchange Share). A fixed-credential Wi-Fi Direct hotspot needs Wi-Fi
 *               on, and an app on Android 10+ cannot turn Wi-Fi on in code, so the screen stops at
 *               LocalHotspotManager.Phase.NEEDS_WIFI and offers the user two ways forward: turn Wi-Fi
 *               on (opens the system Wi-Fi panel), or use the Android hotspot (the LocalOnlyHotspot
 *               with a per-session name and password). One owner of the dialog instead of a copy in
 *               each screen.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.presentation;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

import androidx.fragment.app.Fragment;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.hotspot.LocalHotspotManager;
import org.appdevforall.k2go.ui.dialog.BrandDialog;

/** K2GO-641: the one "Wi-Fi is off" dialog, shared by every share screen. */
public final class WifiOffPrompt {

    private WifiOffPrompt() {}

    /**
     * Build and show the prompt. "Turn on Wi-Fi" opens the system Wi-Fi panel (the user enables it
     * and returns; the screen re-attempts the hotspot when Wi-Fi comes on). "Use Android hotspot"
     * forces the LocalOnlyHotspot path. Not cancelable: the two buttons are the only ways forward.
     * Returns the dialog handle so the caller can dismiss it once Wi-Fi is on.
     */
    public static BrandDialog.Handle show(Fragment f, LocalHotspotManager hs) {
        return new BrandDialog(f.requireContext())
                .setTitle(R.string.k2go_hotspot_wifi_off_title)
                .setMessage(R.string.k2go_hotspot_wifi_off_body)
                .setPositive(R.string.k2go_hotspot_turn_on_wifi, () -> openWifiPanel(f))
                .setNegative(R.string.k2go_hotspot_use_android,
                        () -> hs.useAndroidHotspot(f.requireContext()))
                .setCancelable(false)
                .show();
    }

    /**
     * Open the system Wi-Fi control. On Android 10+ the settings panel floats over the app, so the
     * user flips Wi-Fi on and comes straight back; the full Wi-Fi settings screen is the fallback.
     * NEEDS_WIFI only occurs on API 29+, but the pre-29 branch keeps lint happy.
     */
    private static void openWifiPanel(Fragment f) {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                f.startActivity(new Intent(Settings.Panel.ACTION_WIFI));
                return;
            } catch (ActivityNotFoundException e) {
                // Fall through to the full Wi-Fi settings screen.
            }
        }
        try {
            f.startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
        } catch (ActivityNotFoundException ignored) {
            // No Wi-Fi settings activity to open: the user can still pick the Android hotspot.
        }
    }
}
