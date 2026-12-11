/*
 * ============================================================================
 * Name        : LocationModeLiveData.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-615. Emits when the user turns Location on or off. A hotspot start needs
 *               Location on Android 8 to 12, and a failed start shows "turn on Location". The user
 *               often does that from the quick-settings panel, which does not pause the screen, so
 *               onResume does not run. The hotspot screens observe this LiveData and allow one new
 *               start (HotspotMode.allowNewStart). The receiver is registered only while a screen
 *               observes (onActive / onInactive).
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.location.LocationManager;

import androidx.core.content.ContextCompat;
import androidx.lifecycle.LiveData;

/** Emits a new token on each Location mode change. Observers ignore the value. */
public final class LocationModeLiveData extends LiveData<Long> {

    private final Context app;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            setValue(System.nanoTime());
        }
    };
    private boolean registered;

    /** One per screen: it keeps no value from an earlier screen, and no static state. */
    public LocationModeLiveData(Context ctx) {
        this.app = ctx.getApplicationContext();
    }

    @Override
    protected void onActive() {
        if (registered) return;
        try {
            // A system broadcast: RECEIVER_NOT_EXPORTED still gets it.
            ContextCompat.registerReceiver(app, receiver,
                    new IntentFilter(LocationManager.MODE_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED);
            registered = true;
        } catch (RuntimeException ignored) {
            // Rare; the screens keep their other triggers (resume, a new choice).
        }
    }

    @Override
    protected void onInactive() {
        if (!registered) return;
        try {
            app.unregisterReceiver(receiver);
        } catch (IllegalArgumentException ignored) {
        }
        registered = false;
    }
}
