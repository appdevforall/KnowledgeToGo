/*
 * ============================================================================
 * Name        : WifiDirectHotspotManager.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-127. Brings up a Wi-Fi Direct group-owner AP with a FIXED, caller-supplied
 *               name and passphrase (Android 10+ / API 29, where WifiP2pConfig.Builder can set
 *               them). A legacy Wi-Fi client joins it by name + password, and the AP always sits
 *               at 192.168.49.1 (fixed by the P2P spec's embedded DHCP). This is the preferred
 *               on-phone AP: unlike LocalOnlyHotspot, the credentials are stable across restarts,
 *               so a device that joined before rejoins by itself (K2GO-127).
 *
 *               A Wi-Fi Direct autonomous group OUTLIVES this process (it is not torn down when
 *               the app is killed, unlike a LocalOnlyHotspot reservation). The rule for its start,
 *               its loss and its removal is GroupRun (domain, K2GO-545); this class holds the
 *               framework calls.
 *
 *               This class owns NO user-facing state: it reports through Callbacks, and the single
 *               public hotspot State is published by the caller (LocalHotspotManager), so there is
 *               one source of truth for the UI. Blueprint: LocalStore .../server/Hotspot.kt.
 *
 *               Permissions: CHANGE_WIFI_STATE plus NEARBY_WIFI_DEVICES (API 33+) or
 *               ACCESS_FINE_LOCATION (<= 32), all already declared; the caller grants them at
 *               runtime (HotspotPermissions) before calling start().
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.RequiresApi;

import org.appdevforall.k2go.hotspot.data.ApAddressResolver;
import org.appdevforall.k2go.hotspot.domain.GroupRun;

import java.util.function.Consumer;

/** Preferred on-phone AP: a fixed-credential Wi-Fi Direct group. See the file header. API 29+. */
@RequiresApi(29)
public final class WifiDirectHotspotManager {

    private static final String TAG = "IIAB-WifiDirect";

    /**
     * The Wi-Fi Direct spec fixes the autonomous group owner at this IPv4 through its embedded DHCP.
     * It is NOT the primary source of the AP address (ApAddressResolver is, per ADR-ap-ip-resolution):
     * it is a LOGGED LAST RESORT, used only when the group HAS formed but the resolver could not read
     * its address within budget on this OEM (K2GO-641: the group interface is not enumerable on some
     * Android 11+ builds). The group is kept, not torn down, and the fallback is logged with the device
     * identity so the OEMs that need it are known.
     */
    private static final String GO_ADDRESS_LAST_RESORT = "192.168.49.1";

    /** Results flow back here; all callbacks run on the main thread, exactly one terminal per start(). A group
     *  that failed or got lost is removed before the report. */
    public interface Callbacks {
        /** The group is up at [ipv4] with the given credentials, on the channel [frequencyMhz]. */
        void onUp(String ssid, String passphrase, String ipv4, int frequencyMhz);
        /** The group would not start (no capability, denied, invalid creds, or no address): fall back. */
        void onFailed(String reason);
        /** A running group died on its own (e.g. Wi-Fi switched off). */
        void onLost(String reason);
        /** The devices joined to the running group (K2GO-577) or its channel can have changed. */
        default void onGroup(int clients, int frequencyMhz) { }
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private GroupRun run;   // null until start() has a channel

    public WifiDirectHotspotManager(Context ctx) { this.app = ctx.getApplicationContext(); }

    /**
     * Starts the group with the fixed [ssid]/[passphrase] on [band]
     * (WifiP2pConfig.GROUP_OWNER_BAND_2GHZ / _5GHZ / _AUTO). One start() per instance.
     */
    public void start(String ssid, String passphrase, int band, Callbacks callbacks) {
        final WifiP2pConfig config;
        try {
            config = new WifiP2pConfig.Builder()
                    .setNetworkName(ssid)
                    .setPassphrase(passphrase)
                    .setGroupOperatingBand(band)
                    .build();
        } catch (IllegalArgumentException e) {
            // Invalid name/passphrase (e.g. an edited value out of WPA2 bounds): fail over, do not crash.
            callbacks.onFailed("invalid hotspot name or password: " + e.getMessage());
            return;
        }
        WifiP2pManager mgr = (WifiP2pManager) app.getSystemService(Context.WIFI_P2P_SERVICE);
        if (mgr == null) { callbacks.onFailed("Wi-Fi Direct is not available on this phone"); return; }
        WifiP2pManager.Channel channel = mgr.initialize(app, Looper.getMainLooper(), null);
        if (channel == null) { callbacks.onFailed("Wi-Fi Direct could not be initialized (Wi-Fi off?)"); return; }

        run = new GroupRun(new P2pPort(mgr, channel, config), new GroupRun.Listener() {
            @Override public void onUp(GroupRun.Group g) {
                Log.i(TAG, "group up: " + g.ssid + " at " + g.ipv4 + ", " + g.frequencyMhz + " MHz");
                callbacks.onUp(g.ssid, g.passphrase, g.ipv4 != null ? g.ipv4 : lastResortAddress(),
                        g.frequencyMhz);
            }
            @Override public void onFailed(String reason) { callbacks.onFailed(reason); }
            @Override public void onLost(String reason) { callbacks.onLost(reason); }
            @Override public void onGroup(GroupRun.Group g) { callbacks.onGroup(g.clients, g.frequencyMhz); }
        });
        run.start();
    }

    /** Ends the run at any time; [onGone] runs on the main thread when the group is really gone. */
    public void stop(Runnable onGone) {
        if (run == null) onGone.run();
        else run.stop(onGone);
    }

    // K2GO-641: log the device, so the OEMs that hide the address are known.
    private static String lastResortAddress() {
        Log.w(TAG, "address resolver blind; using the spec GO address " + GO_ADDRESS_LAST_RESORT
                + " [" + Build.MANUFACTURER + " " + Build.MODEL
                + ", Android " + Build.VERSION.RELEASE + " / API " + Build.VERSION.SDK_INT + "]");
        return GO_ADDRESS_LAST_RESORT;
    }

    /** The framework calls of one run. */
    @SuppressLint("MissingPermission")   // the caller checks it; a denial arrives as SecurityException
    private final class P2pPort implements GroupRun.Port {

        private final WifiP2pManager mgr;
        private final WifiP2pManager.Channel channel;
        private final WifiP2pConfig config;
        private BroadcastReceiver watcher;

        P2pPort(WifiP2pManager mgr, WifiP2pManager.Channel channel, WifiP2pConfig config) {
            this.mgr = mgr;
            this.channel = channel;
            this.config = config;
        }

        @Override public void create(Consumer<GroupRun.Refusal> answer) {
            try {
                mgr.createGroup(channel, config, new WifiP2pManager.ActionListener() {
                    @Override public void onSuccess() { answer.accept(null); }
                    @Override public void onFailure(int reason) {
                        Log.i(TAG, "createGroup: " + reasonText(reason));
                        // K2GO-641: BUSY means the P2P subsystem is still coming up (e.g. right after Wi-Fi
                        // is switched back on). ERROR is the framework's generic failure, often the same
                        // transition, so it is retried too (a heuristic). P2P_UNSUPPORTED is permanent.
                        answer.accept(new GroupRun.Refusal(reasonText(reason),
                                reason == WifiP2pManager.BUSY || reason == WifiP2pManager.ERROR));
                    }
                });
            } catch (SecurityException e) {
                answer.accept(new GroupRun.Refusal("permission denied: " + e.getMessage(), false));
            }
        }

        @Override public void remove(Consumer<Boolean> answer) {
            try {
                mgr.removeGroup(channel, new WifiP2pManager.ActionListener() {
                    @Override public void onSuccess() { answer.accept(true); }
                    @Override public void onFailure(int reason) { answer.accept(false); }
                });
            } catch (SecurityException e) {
                Log.w(TAG, "removeGroup denied: " + e.getMessage());
                answer.accept(false);
            }
        }

        // K2GO-471: the address comes from the one producer (framework-authoritative + java.net), with the
        // group interface as a hint.
        @Override public void query(Consumer<GroupRun.Group> answer) {
            try {
                mgr.requestGroupInfo(channel, g -> answer.accept(g == null ? null
                        : new GroupRun.Group(g.getNetworkName(), g.getPassphrase(),
                                ApAddressResolver.resolveOnce(app, g.getInterface()),
                                g.getClientList().size(), g.getFrequency())));
            } catch (SecurityException e) {
                Log.w(TAG, "requestGroupInfo denied: " + e.getMessage());
                answer.accept(null);
            }
        }

        @Override public void watch() {
            watcher = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    run.changed(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION.equals(i.getAction())
                            && i.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                                == WifiP2pManager.WIFI_P2P_STATE_DISABLED);
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
            f.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION);
            // Only the system sends these, so the receiver may be exported (required on API 33+).
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(watcher, f, Context.RECEIVER_EXPORTED);
            else app.registerReceiver(watcher, f);
        }

        @Override public void release() {
            if (watcher != null) app.unregisterReceiver(watcher);
            watcher = null;
            channel.close();
        }

        @Override public void later(long delayMs, Runnable r) { main.postDelayed(r, delayMs); }
    }

    private static String reasonText(int reason) {
        switch (reason) {
            case WifiP2pManager.P2P_UNSUPPORTED: return "this phone does not support Wi-Fi Direct";
            case WifiP2pManager.BUSY: return "Wi-Fi is busy or switched off";
            case WifiP2pManager.ERROR: return "Android reported an error (Wi-Fi may be off)";
            default: return "reason " + reason;
        }
    }
}
