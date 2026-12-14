/*
 * ============================================================================
 * Name        : WifiStateLiveData.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-641. Emits when the user turns Wi-Fi on or off. The hotspot checklist
 *               (ADR-K2GO-641) turns the Wi-Fi row's check green the instant Wi-Fi comes on, so the
 *               user does nothing in the app on return. Mirrors LocationModeLiveData: the receiver is
 *               registered only while a screen observes (onActive / onInactive), it keeps no value and
 *               no static state, so it is a trigger, not a second source of "is Wi-Fi on".
 *               Unlike LocationModeLiveData's MODE_CHANGED, WIFI_STATE_CHANGED is sticky and also fires
 *               for the off transition, so an observer that only wants "Wi-Fi came back on" reads the
 *               live state (LocalHotspotManager.isWifiEnabled) and acts only when it is on.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.WifiManager;

import androidx.core.content.ContextCompat;
import androidx.lifecycle.LiveData;

/** Emits a new token on each Wi-Fi state change. Observers ignore the value and re-read the state. */
public final class WifiStateLiveData extends LiveData<Long> {

    private final Context app;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            setValue(System.nanoTime());
        }
    };
    private boolean registered;

    /** One per screen: it keeps no value from an earlier screen, and no static state. */
    public WifiStateLiveData(Context ctx) {
        this.app = ctx.getApplicationContext();
    }

    @Override
    protected void onActive() {
        if (registered) {
            return;
        }
        try {
            // A system broadcast: RECEIVER_NOT_EXPORTED still gets it.
            ContextCompat.registerReceiver(app, receiver,
                    new IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED);
            registered = true;
        } catch (RuntimeException ignored) {
            // Rare; the screens keep their other triggers (resume, a new choice).
        }
    }

    @Override
    protected void onInactive() {
        if (!registered) {
            return;
        }
        try {
            app.unregisterReceiver(receiver);
        } catch (IllegalArgumentException ignored) {
        }
        registered = false;
    }
}
