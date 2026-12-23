/*
 * ============================================================================
 * Name        : LeftoverGroupCleaner.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-545. At app start, removes the Wi-Fi Direct group that an earlier process of
 *               this app left up (a crash, or the system killed it). Without it, the hotspot stays on
 *               with no screen and no holder until the next hotspot start. Best effort: it needs
 *               Wi-Fi, the hotspot permission and, on Android 10 to 12, Location services.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.data;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.RequiresApi;

import org.appdevforall.k2go.hotspot.HotspotPermissions;
import org.appdevforall.k2go.hotspot.LocalHotspotManager;
import org.appdevforall.k2go.hotspot.domain.HotspotCredentials;
import org.appdevforall.k2go.hotspot.domain.LeftoverGroup;
import org.appdevforall.k2go.util.AppExecutors;

/** See the file header. */
public final class LeftoverGroupCleaner {

    private static final String TAG = "IIAB-LeftoverGroup";

    private LeftoverGroupCleaner() {}

    /** Call once from Application.onCreate. Returns at once; the work runs in the background. */
    @SuppressLint("NewApi")   // supportsFixedCredentials is false below API 29
    public static void run(Context context) {
        final Context app = context.getApplicationContext();
        if (!LocalHotspotManager.supportsFixedCredentials(app) || !HotspotPermissions.granted(app)) return;
        AppExecutors.get().io().execute(() -> {   // the first preferences read hits the disk
            HotspotCredentialsStore store = new HotspotCredentialsStore(app);
            final String defaultName = HotspotCredentials.name(store.defaultSuffix());
            final String customName = HotspotCredentials.name(store.customSuffix());
            new Handler(Looper.getMainLooper()).post(() -> check(app, defaultName, customName));
        });
    }

    @RequiresApi(29)
    @SuppressLint("MissingPermission")   // run() checked it
    private static void check(Context app, String... ownNames) {
        final WifiP2pManager mgr = (WifiP2pManager) app.getSystemService(Context.WIFI_P2P_SERVICE);
        final WifiP2pManager.Channel channel =
                mgr == null ? null : mgr.initialize(app, Looper.getMainLooper(), null);
        if (channel == null) return;
        try {
            mgr.requestGroupInfo(channel, group -> {
                // A hotspot that started in the meantime removes the old group itself, then makes its own.
                if (group == null || !LocalHotspotManager.get().isIdle()
                        || !LeftoverGroup.isOurs(group.isGroupOwner(), group.getNetworkName(), ownNames)) {
                    channel.close();
                    return;
                }
                Log.i(TAG, "removing the group of an earlier process: " + group.getNetworkName());
                mgr.removeGroup(channel, new WifiP2pManager.ActionListener() {
                    @Override public void onSuccess() { channel.close(); }
                    @Override public void onFailure(int reason) {
                        Log.w(TAG, "removeGroup failed: " + reason);
                        channel.close();
                    }
                });
            });
        } catch (SecurityException e) {
            Log.w(TAG, "denied: " + e.getMessage());
            channel.close();
        }
    }
}
