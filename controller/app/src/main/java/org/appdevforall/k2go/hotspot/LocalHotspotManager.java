/*
 * ============================================================================
 * Name        : LocalHotspotManager.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Owns a Wi-Fi LocalOnlyHotspot reservation (ADFA-4520). Unlike the
 *               system "Mobile Hotspot" toggle, LocalOnlyHotspot never goes through
 *               the carrier tethering-entitlement check, so it works with no SIM and
 *               no data plan. The reservation is process-bound: it stays up while this
 *               app process is alive and is torn down on close() or process death.
 *               API 26+ only; callers must gate on Build.VERSION and hold CHANGE_WIFI_STATE
 *               plus the hotspot permission from HotspotPermissions (NEARBY_WIFI_DEVICES on
 *               API 33+, or ACCESS_FINE_LOCATION with Location services on 32 and below).
 *
 *               V1 scope (ADFA-4520): manual opt-in from Advanced settings, plus a
 *               contextual recommendation surfaced only when BOTH conditions hold
 *               (no SIM AND the native hotspot was tried and did not come up).
 *               Keeping the reservation alive across app backgrounding via the
 *               foreground WatchdogService is a deliberate follow-up.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import org.appdevforall.k2go.hotspot.data.ApAddressResolver;
import org.appdevforall.k2go.hotspot.domain.HotspotBand;
import org.appdevforall.k2go.hotspot.domain.HotspotHolders;
import org.appdevforall.k2go.hotspot.domain.LocalOnlyRun;

/**
 * App-scoped singleton that starts/stops a LocalOnlyHotspot and publishes its state.
 * Not an Android component; the reservation lives as long as the process does.
 */
public final class LocalHotspotManager {

    private static final String TAG = "IIAB-LocalHotspot";

    public enum Phase { OFF, STARTING, ON, FAILED, NEEDS_WIFI }

    /** Immutable snapshot of the hotspot state for the UI to render. */
    public static final class State {
        public final Phase phase;
        public final String ssid;       // non-null only when phase == ON
        public final String passphrase; // non-null only when phase == ON
        public final int failureReason; // valid only when phase == FAILED
        // K2GO-375: the AP interface's reachable IPv4, owned here (the reservation's owner) so both
        // Connect and Clone read one source instead of each re-deriving it. Non-null only once the AP
        // interface has been assigned its address: ON is first emitted with this null (the reservation
        // reports started before the interface has an IP), then re-emitted with the resolved value.
        public final String hotspotIp;
        // K2GO-577: devices joined to the hotspot, so a screen can warn before it turns the hotspot off.
        // Known only for the Wi-Fi Direct group; CLIENTS_UNKNOWN for a LocalOnlyHotspot (no public API).
        public final int clients;
        // K2GO-686: the channel of the hotspot in MHz. Known only for the Wi-Fi Direct group; 0 for a
        // LocalOnlyHotspot (its band cannot be read before Android 16).
        public final int frequencyMhz;

        State(Phase phase, String ssid, String passphrase, int failureReason, String hotspotIp, int clients,
              int frequencyMhz) {
            this.phase = phase;
            this.ssid = ssid;
            this.passphrase = passphrase;
            this.failureReason = failureReason;
            this.hotspotIp = hotspotIp;
            this.clients = clients;
            this.frequencyMhz = frequencyMhz;
        }

        /** True when someone is, or may be, joined to the hotspot. */
        public boolean mayHaveClients() { return phase == Phase.ON && clients != 0; }

        /** True when the hotspot is up and a phone with only 2.4 GHz cannot see it. */
        public boolean hiddenFromOnly24() {
            return phase == Phase.ON && HotspotBand.hiddenFromOnly24(frequencyMhz);
        }

        static State off() { return new State(Phase.OFF, null, null, 0, null, 0, 0); }
        // K2GO-641: a fixed-credential Wi-Fi Direct hotspot needs Wi-Fi on, and an app on Android 10+
        // cannot enable it in code. Parked here until the user turns Wi-Fi on or picks the Android
        // hotspot. No ssid/pass/ip and no clients, so it mirrors off().
        static State needsWifi() { return new State(Phase.NEEDS_WIFI, null, null, 0, null, 0, 0); }
        static State starting() { return new State(Phase.STARTING, null, null, 0, null, 0, 0); }
        static State on(String ssid, String pass, String ip, int clients, int frequencyMhz) {
            return new State(Phase.ON, ssid, pass, 0, ip, clients, frequencyMhz);
        }
        static State failed(int reason) { return new State(Phase.FAILED, null, null, reason, null, 0, 0); }
    }

    private static final LocalHotspotManager INSTANCE = new LocalHotspotManager();

    public static LocalHotspotManager get() { return INSTANCE; }

    private final MutableLiveData<State> state = new MutableLiveData<>(State.off());

    // K2GO-561: who uses the hotspot. stop() empties it: the hotspot is gone for everyone.
    private final HotspotHolders holders = new HotspotHolders();

    // K2GO-375: the AP interface gets its IPv4 a beat after onStarted fires, and that assignment is not
    // a default-network change (the AP is never the default network), so no ConnectivityManager callback
    // announces it. Poll for it on the main looper and re-emit State once it lands. Bounded so it can
    // never spin forever; generation invalidates a poll the moment a newer start()/stop() supersedes it.
    private final Handler pollHandler = new Handler(Looper.getMainLooper());
    private static final long AP_IP_POLL_MS = 1000L;
    private static final int AP_IP_MAX_POLLS = 120;   // ~2 min safety cap (mirrors CloneFragment's budget)
    private int generation = 0;

    // K2GO-471: terminal reason when the hotspot started but its IPv4 never resolved within budget.
    // Distinct from the LocalOnlyHotspotCallback.ERROR_* codes (1..4), so the UI can tell this apart
    // and offer a retry instead of the "couldn't start the hotspot" / enable-location hint.
    public static final int REASON_ADDRESS_UNRESOLVED = 1001;

    /** {@link State#clients} when the hotspot cannot report its clients (LocalOnlyHotspot). */
    public static final int CLIENTS_UNKNOWN = -1;

    // K2GO-545: the one owner of the LocalOnlyHotspot. Set at its first start (API 26+).
    private LocalOnlyRun<WifiManager.LocalOnlyHotspotReservation> localOnly;

    // K2GO-127: the preferred fixed-credential Wi-Fi Direct path. Non-null while a WFD group is
    // attempting, up or on its way out (K2GO-545); the LocalOnlyHotspot is the fallback below it. At
    // most one is active: a new start waits in whenGroupGone().
    private Object wifiDirect;  // WifiDirectHotspotManager (Object so this file compiles on API < 29)
    private org.appdevforall.k2go.hotspot.data.HotspotCredentialsStore credsStore;

    // K2GO-127: synchronous re-entry guard. ensureHotspot() calls start() on setMode AND on every
    // render; the STARTING LiveData state is posted asynchronously, so two rapid calls both passed
    // the phase check and raced (Wi-Fi Direct + LocalOnlyHotspot started at once). This flag blocks
    // re-entry immediately and is cleared the moment any terminal state (ON/OFF/FAILED) is published.
    private volatile boolean starting;

    // Reactive half of the AND trigger: set when the user opens the native hotspot
    // settings, so the UI can later check "tried native + still no hotspot + no SIM".
    private volatile boolean nativeHotspotAttempted = false;

    private LocalHotspotManager() {}

    public LiveData<State> state() { return state; }

    // K2GO-127: every state change flows through here so the synchronous re-entry guard clears on any
    // terminal state. STARTING keeps the guard set (a start is still in flight, e.g. WFD -> LOH fallback).
    private void publish(State s) {
        if (s.phase != Phase.STARTING) starting = false;
        state.postValue(s);
    }

    /** True when the underlying API is available (Android 8.0+). */
    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O;
    }

    /**
     * Whether this phone can hold a FIXED hotspot name/password/band (Wi-Fi Direct, API 29+). Below
     * this the hotspot falls back to LocalOnlyHotspot with random credentials, so a custom name,
     * password or band does not apply. One owner of this fact for both start()'s path selection and
     * the settings UI.
     */
    public static boolean supportsFixedCredentials(Context ctx) {
        return Build.VERSION.SDK_INT >= 29
                && ctx.getApplicationContext().getPackageManager()
                        .hasSystemFeature(android.content.pm.PackageManager.FEATURE_WIFI_DIRECT);
    }

    /**
     * K2GO-641: whether Wi-Fi is on right now. The single, live source of this fact (read on demand,
     * never cached in a field): the fixed-credential Wi-Fi Direct hotspot path needs Wi-Fi on, and an
     * app on Android 10+ cannot turn Wi-Fi on in code, so the UI must ask the user.
     */
    public static boolean isWifiEnabled(Context ctx) {
        WifiManager wifi = (WifiManager) ctx.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
        return wifi != null && wifi.isWifiEnabled();
    }

    /**
     * K2GO-686: true when this phone has no 5 GHz Wi-Fi, so it cannot see a 5 GHz hotspot. False while
     * Wi-Fi is off: an older Android then reports no band at all.
     */
    public static boolean hasOnly24Ghz(Context ctx) {
        WifiManager wifi = (WifiManager) ctx.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
        return wifi != null && wifi.isWifiEnabled() && !wifi.is5GHzBandSupported();
    }

    public void markNativeHotspotAttempted() { nativeHotspotAttempted = true; }
    public boolean wasNativeHotspotAttempted() { return nativeHotspotAttempted; }
    public void clearNativeHotspotAttempted() { nativeHotspotAttempted = false; }

    public boolean isOn() {
        State s = state.getValue();
        return s != null && s.phase == Phase.ON;
    }

    public boolean isFailed() {
        State s = state.getValue();
        return s != null && s.phase == Phase.FAILED;
    }

    /** Nothing runs, nothing starts and no group is on its way out. Main thread. */
    public boolean isIdle() { return !starting && wifiDirect == null && !isOn(); }

    /**
     * Starts a LocalOnlyHotspot. Caller must have already granted CHANGE_WIFI_STATE and the
     * hotspot permission (see HotspotPermissions); on API 32 and below that also needs Location
     * services on. Otherwise onFailed fires.
     */
    // NewApi is suppressed because every API-26 reference below is protected by the
    // explicit Build.VERSION.SDK_INT guard (lint cannot see through isSupported(), and
    // @RequiresApi does not cover the anonymous callback class). MissingPermission is
    // suppressed because CHANGE_WIFI_STATE and the hotspot permission (HotspotPermissions) are
    // requested at runtime.
    @SuppressLint({"MissingPermission", "NewApi"})
    public void start(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            publish(State.failed(0));
            return;
        }
        if (starting) return;   // synchronous guard: the STARTING LiveData state is posted async
        State cur = state.getValue();
        if (cur != null && cur.phase == Phase.ON) {
            return; // already up
        }
        // K2GO-641: already parked on NEEDS_WIFI with Wi-Fi still off. A screen that re-applies its
        // hotspot hold on every render (Clone, Content Exchange) would otherwise loop through start()
        // and re-post NEEDS_WIFI forever. Make the parked state idempotent, the way the ON check above
        // is. The instant Wi-Fi comes on, isWifiEnabled is true, so this does not block and the attempt
        // proceeds to the Wi-Fi Direct path below.
        if (cur != null && cur.phase == Phase.NEEDS_WIFI && !isWifiEnabled(context)) {
            return;
        }
        starting = true;
        final Context app = context.getApplicationContext();
        generation++;   // K2GO-375: a fresh attempt invalidates any poll left over from a prior reservation
        publish(State.starting());
        // K2GO-127: prefer a fixed-credential Wi-Fi Direct group (API 29+, if the phone reports
        // support). Any failure or incapability falls back to the proven LocalOnlyHotspot.
        if (supportsFixedCredentials(app)) {
            // K2GO-641: Wi-Fi Direct cannot form a group while Wi-Fi is off (the P2P subsystem sits in
            // P2pDisabledState and drops createGroup), and an app on Android 10+ cannot enable Wi-Fi.
            // Ask the user rather than silently fall back to a LocalOnlyHotspot, whose name and
            // password change every session. publish() clears the synchronous guard here (NEEDS_WIFI
            // is not STARTING), so a later retry or useAndroidHotspot() can run.
            if (!isWifiEnabled(app)) {
                publish(State.needsWifi());
                return;
            }
            startWifiDirect(app, null);
            return;
        }
        startLocalOnlyWhenFree(app);
    }

    /**
     * K2GO-641: the "Use Android hotspot" choice from the Wi-Fi-off prompt. Forces the LocalOnlyHotspot
     * path regardless of Wi-Fi Direct support, so the user can share with Wi-Fi off (the LocalOnlyHotspot
     * runs the chip in AP mode, independent of the Wi-Fi switch). It accepts the random, per-session name
     * and password that path assigns. Mirrors start()'s preamble but skips the Wi-Fi Direct branch.
     */
    public void useAndroidHotspot(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            publish(State.failed(0));
            return;
        }
        if (starting) return;
        State cur = state.getValue();
        if (cur != null && cur.phase == Phase.ON) {
            return;
        }
        starting = true;
        generation++;
        publish(State.starting());
        startLocalOnlyWhenFree(context.getApplicationContext());
    }

    private void startLocalOnlyWhenFree(Context app) {
        final int gen = generation;
        whenGroupGone(() -> { if (gen == generation) startLocalOnly(app); });
    }

    /** Runs [r] when no Wi-Fi Direct group of this manager is left: at once, or after its removal. */
    @SuppressLint("NewApi")   // wifiDirect is set only on API 29+
    private void whenGroupGone(Runnable r) {
        if (wifiDirect == null) r.run();
        else ((WifiDirectHotspotManager) wifiDirect).stop(r);
    }

    /**
     * K2GO-686: starts the running hotspot again on 2.4 GHz, for phones that have no 5 GHz. The name and
     * the password stay, and so do the holders. The saved band does not change: the next start uses it.
     * Joined devices lose their connection, so the screen asks first when {@link State#mayHaveClients()}.
     */
    @SuppressLint("NewApi")   // wifiDirect is set only on API 29+
    public void switchTo24Ghz(Context context) {
        if (starting || !isOn() || wifiDirect == null) return;
        starting = true;
        generation++;
        publish(State.starting());
        startWifiDirect(context.getApplicationContext(), HotspotBand.TWO_GHZ);
    }

    /** [forced] is the band of this start only; null uses the saved band. */
    @androidx.annotation.RequiresApi(29)
    private void startWifiDirect(final Context app, final HotspotBand forced) {
        if (credsStore == null) {
            credsStore = new org.appdevforall.k2go.hotspot.data.HotspotCredentialsStore(app);
        }
        final int gen = generation;
        final org.appdevforall.k2go.hotspot.data.HotspotCredentialsStore store = credsStore;
        // Resolve the stored credentials off the main thread (the first SharedPreferences read hits
        // disk), then launch Wi-Fi Direct back on the main thread where the P2P callbacks must run.
        org.appdevforall.k2go.util.AppExecutors.get().io().execute(() -> {
            final org.appdevforall.k2go.hotspot.data.HotspotCredentialsStore.Creds c = store.resolve();
            final HotspotBand band = forced != null ? forced : store.band();
            store.setLastStarted(c.name);
            new Handler(Looper.getMainLooper()).post(() -> whenGroupGone(() -> {
                if (gen != generation) return;   // superseded by a newer start/stop in the meantime
                launchWifiDirect(app, c, band, gen);
            }));
        });
    }

    @androidx.annotation.RequiresApi(29)
    private static int p2pBand(HotspotBand band) {
        switch (band) {
            case FIVE_GHZ:
                return android.net.wifi.p2p.WifiP2pConfig.GROUP_OWNER_BAND_5GHZ;
            case AUTO:
                return android.net.wifi.p2p.WifiP2pConfig.GROUP_OWNER_BAND_AUTO;
            default:
                return android.net.wifi.p2p.WifiP2pConfig.GROUP_OWNER_BAND_2GHZ;
        }
    }

    @androidx.annotation.RequiresApi(29)
    private void launchWifiDirect(final Context app,
            final org.appdevforall.k2go.hotspot.data.HotspotCredentialsStore.Creds c,
            final HotspotBand band, final int gen) {
        final WifiDirectHotspotManager m = new WifiDirectHotspotManager(app);
        wifiDirect = m;
        m.start(c.name, c.passphrase, p2pBand(band),
                new WifiDirectHotspotManager.Callbacks() {
                    @Override public void onUp(String ssid, String pass, String ip, int mhz) {
                        if (gen != generation) return;   // superseded: stop() already ended this run
                        Log.d(TAG, "Wi-Fi Direct up, ssid=" + ssid);
                        publish(State.on(ssid, pass, ip, 0, mhz));
                    }
                    @Override public void onGroup(int count, int mhz) {
                        State cur = state.getValue();
                        if (gen != generation || cur == null || cur.phase != Phase.ON
                                || (cur.clients == count && cur.frequencyMhz == mhz)) return;
                        publish(State.on(cur.ssid, cur.passphrase, cur.hotspotIp, count, mhz));
                    }
                    @Override public void onFailed(String reason) {
                        Log.w(TAG, "Wi-Fi Direct unavailable, falling back to LocalOnlyHotspot: " + reason);
                        if (wifiDirect == m) wifiDirect = null;
                        if (gen != generation) return;
                        startLocalOnly(app);   // the proven fallback (random credentials)
                    }
                    @Override public void onLost(String reason) {
                        Log.w(TAG, "Wi-Fi Direct group lost: " + reason);
                        if (wifiDirect == m) wifiDirect = null;
                        if (gen != generation) return;
                        publish(State.off());
                    }
                });
    }

    @SuppressLint("NewApi")
    private void startLocalOnly(Context app) {
        if (localOnly == null) localOnly = new LocalOnlyRun<>(new LocalOnlyPort(app));
        localOnly.start(new LocalOnlyRun.Listener<WifiManager.LocalOnlyHotspotReservation>() {
            @Override
            public void onUp(WifiManager.LocalOnlyHotspotReservation res) {
                String ssid = null, pass = null;
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                            && res.getSoftApConfiguration() != null) {
                        android.net.wifi.SoftApConfiguration c = res.getSoftApConfiguration();
                        ssid = c.getSsid();
                        pass = c.getPassphrase();
                    } else if (res.getWifiConfiguration() != null) {
                        android.net.wifi.WifiConfiguration wc = res.getWifiConfiguration();
                        ssid = wc.SSID;
                        pass = wc.preSharedKey;
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "Could not read hotspot config: " + t.getMessage());
                }
                ssid = unquote(ssid);
                pass = unquote(pass);
                // ON is emitted with no IP yet; the poll re-emits once the AP interface has one.
                publish(State.on(ssid, pass, null, CLIENTS_UNKNOWN, 0));
                beginHotspotIpPoll(app, ssid, pass);
            }

            @Override
            public void onStopped() {
                generation++;   // K2GO-375: stop any in-flight AP-IP poll
                publish(State.off());
            }

            @Override
            public void onFailed(int reason) {
                generation++;   // K2GO-375: stop any in-flight AP-IP poll
                publish(State.failed(reason));
            }
        });
    }

    /** The framework calls for LocalOnlyRun. */
    @SuppressLint({"MissingPermission", "NewApi"})
    private static final class LocalOnlyPort implements LocalOnlyRun.Port<WifiManager.LocalOnlyHotspotReservation> {
        private final Context app;

        LocalOnlyPort(Context app) { this.app = app; }

        @Override
        public void request(LocalOnlyRun.Answer<WifiManager.LocalOnlyHotspotReservation> answer) {
            WifiManager wifi = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
            if (wifi == null) {
                answer.failed(WifiManager.LocalOnlyHotspotCallback.ERROR_GENERIC);
                return;
            }
            try {
                wifi.startLocalOnlyHotspot(new WifiManager.LocalOnlyHotspotCallback() {
                    @Override
                    public void onStarted(WifiManager.LocalOnlyHotspotReservation res) {
                        Log.d(TAG, "LocalOnlyHotspot started");
                        answer.started(res);
                    }

                    @Override
                    public void onStopped() {
                        Log.d(TAG, "LocalOnlyHotspot stopped");
                        answer.stopped();
                    }

                    @Override
                    public void onFailed(int reason) {
                        Log.w(TAG, "LocalOnlyHotspot failed, reason=" + reason);
                        answer.failed(reason);
                    }
                }, new Handler(Looper.getMainLooper()));
            } catch (SecurityException se) {
                Log.w(TAG, "startLocalOnlyHotspot denied: " + se.getMessage());
                answer.failed(WifiManager.LocalOnlyHotspotCallback.ERROR_GENERIC);
            } catch (IllegalStateException ise) {
                // e.g. Wi-Fi off, or a hotspot already active.
                Log.w(TAG, "startLocalOnlyHotspot illegal state: " + ise.getMessage());
                answer.failed(WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE);
            }
        }

        @Override
        public void close(WifiManager.LocalOnlyHotspotReservation reservation) {
            try {
                reservation.close();
            } catch (Throwable t) {
                Log.w(TAG, "Error closing reservation: " + t.getMessage());
            }
        }
    }

    /** Starts the hotspot, or keeps it up, on behalf of [holder]. */
    public void acquire(Context context, HotspotHolders.Holder holder) {
        holders.add(holder);
        start(context);
    }

    /** True when [holder] asked for the hotspot and did not give it back, also while it waits for Wi-Fi. */
    public boolean isHeldBy(HotspotHolders.Holder holder) { return holders.isHeldBy(holder); }

    /** True when releasing [holder] stops a hotspot that someone is, or may be, joined to. */
    public boolean releaseDropsClients(HotspotHolders.Holder holder) {
        State s = state.getValue();
        return s != null && s.mayHaveClients() && holders.isOnly(holder);
    }

    /** [holder] no longer needs the hotspot. Stops it when no other holder is left. */
    public void release(HotspotHolders.Holder holder) {
        if (holders.releaseLast(holder)) stop();
    }

    /** Tears down the hotspot (Wi-Fi Direct group or LocalOnlyHotspot reservation), if any. */
    public void stop() { stop(null); }

    /**
     * Tears down the hotspot and publishes OFF, then runs [onDone] on the main thread. [onDone] fires
     * only after the Wi-Fi Direct removeGroup has actually completed, so a terminal shutdown ("Turn off
     * K2Go") can wait for the radio to be gone before it kills the process (K2GO-470): the Wi-Fi Direct
     * group is autonomous and outlives the process otherwise. [onDone] runs at once when nothing is up.
     */
    public void stop(Runnable onDone) {
        holders.clear();
        generation++;   // K2GO-375: stop any in-flight AP-IP poll before any async teardown
        if (localOnly != null) localOnly.stop();
        // K2GO-127: the group outlives the process, so it needs an explicit removal. The removal is async:
        // onDone, and a start that comes now, wait until it is over (K2GO-470, K2GO-545).
        final Object leaving = wifiDirect;
        whenGroupGone(() -> { if (wifiDirect == leaving) wifiDirect = null; });
        if (onDone != null) whenGroupGone(onDone);
        publish(State.off());   // UI reflects OFF now; the Wi-Fi Direct removeGroup finishes in the bg
    }

    /**
     * K2GO-375 / K2GO-471: resolve the AP IPv4 through the one producer (ApAddressResolver) and re-emit
     * State with it. Runs on the main looper, re-scheduling once a second until the address appears or
     * the safety cap is hit. Bails the instant its generation is superseded (a newer start/stop) or the
     * phase is no longer ON, so it never outlives the reservation it was started for. K2GO-471: on
     * exhaustion it publishes a FAILED terminal (REASON_ADDRESS_UNRESOLVED) instead of returning
     * silently, so the UI never sits forever on "Finding hotspot address...".
     */
    private void beginHotspotIpPoll(final Context ctx, final String ssid, final String pass) {
        final int gen = generation;
        pollHandler.post(new Runnable() {
            private int tries = 0;
            @Override public void run() {
                if (gen != generation) return;                      // superseded by a newer start/stop
                State cur = state.getValue();
                if (cur == null || cur.phase != Phase.ON) return;   // no longer ON
                if (cur.hotspotIp != null) return;                  // already resolved
                String ip = ApAddressResolver.resolveOnce(ctx, null);
                if (ip != null) {
                    publish(State.on(ssid, pass, ip, CLIENTS_UNKNOWN, 0));            // resolved: re-emit through the one path
                    return;
                }
                if (++tries >= AP_IP_MAX_POLLS) {                    // K2GO-471: terminal, not a silent stop
                    // K2GO-615: a terminal gives the reservation back. Else the system keeps it, and each
                    // later start fails at once with "Caller already has an active request".
                    generation++;
                    if (localOnly != null) localOnly.stop();
                    publish(State.failed(REASON_ADDRESS_UNRESOLVED));
                    return;
                }
                pollHandler.postDelayed(this, AP_IP_POLL_MS);
            }
        });
    }

    private static String unquote(String s) {
        if (s == null) return null;
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }
}
