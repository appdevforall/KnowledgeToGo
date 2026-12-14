/*
 * ============================================================================
 * Name        : HotspotPrereqReader.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-641. Reads the live device state the hotspot checklist needs and funnels it
 *               through the one rule (HotspotPrereqs). Each fact has one source: Wi-Fi on and
 *               Wi-Fi Direct support from LocalHotspotManager (the hotspot owner), Location services
 *               from LocationManager. No cache: read on demand, like isWifiEnabled. See ADR-K2GO-641.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.data;

import android.annotation.SuppressLint;
import android.content.Context;
import android.location.LocationManager;
import android.os.Build;
import android.provider.Settings;

import org.appdevforall.k2go.hotspot.LocalHotspotManager;
import org.appdevforall.k2go.hotspot.domain.HotspotPrereq;
import org.appdevforall.k2go.hotspot.domain.HotspotPrereqs;

import java.util.List;

/** Live reader for the hotspot preconditions. Stateless; every method reads the current state. */
public final class HotspotPrereqReader {

    private HotspotPrereqReader() {}

    /** The toggles the hotspot needs that are off right now (empty means it can start). */
    public static List<HotspotPrereq> missing(Context ctx) {
        Context app = ctx.getApplicationContext();
        return HotspotPrereqs.missing(
                Build.VERSION.SDK_INT,
                LocalHotspotManager.supportsFixedCredentials(app),
                LocalHotspotManager.isWifiEnabled(app),
                isLocationOn(app));
    }

    /** Whether one precondition is satisfied right now (for a checklist row's live green check). */
    public static boolean isMet(Context ctx, HotspotPrereq prereq) {
        Context app = ctx.getApplicationContext();
        return prereq == HotspotPrereq.WIFI
                ? LocalHotspotManager.isWifiEnabled(app)
                : isLocationOn(app);
    }

    /**
     * The Location services master toggle (not the ACCESS_FINE_LOCATION permission).
     * LocationManager.isLocationEnabled from API 28; LOCATION_MODE below it (minSdk 24).
     */
    @SuppressLint("NewApi")
    @SuppressWarnings("deprecation")   // Settings.Secure.LOCATION_MODE is the only reader below API 28
    public static boolean isLocationOn(Context ctx) {
        LocationManager lm = (LocationManager) ctx.getApplicationContext()
                .getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return lm.isLocationEnabled();
        }
        try {
            int mode = Settings.Secure.getInt(
                    ctx.getApplicationContext().getContentResolver(), Settings.Secure.LOCATION_MODE);
            return mode != Settings.Secure.LOCATION_MODE_OFF;
        } catch (Settings.SettingNotFoundException e) {
            return false;
        }
    }
}
