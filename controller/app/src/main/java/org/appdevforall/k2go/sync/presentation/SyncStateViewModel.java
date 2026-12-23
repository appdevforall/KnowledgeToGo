/*
 * ============================================================================
 * Name        : SyncStateViewModel.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Activity-scoped holder for the Share feature's TransportEngine,
 *               so an in-flight rsync transfer is NOT tied to a single
 *               SyncFragment instance and survives a configuration-change
 *               recreation (theme toggle / rotation). The transport holds a
 *               Process/socket (no Context/View), so it is leak-safe to keep
 *               here. ADFA-4492 (3b-2).
 * ============================================================================
 */
package org.appdevforall.k2go.sync.presentation;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.util.Log;

import androidx.lifecycle.ViewModel;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.RsyncManager;
import org.appdevforall.k2go.SyncHandshakeHelper;
import org.appdevforall.k2go.SystemStateEvaluator;
import org.appdevforall.k2go.hotspot.LocalHotspotManager;
import org.appdevforall.k2go.sync.cable.data.CableSession;
import org.appdevforall.k2go.sync.cable.data.ChunkedPull;
import org.appdevforall.k2go.sync.cable.data.SenderReach;
import org.appdevforall.k2go.sync.domain.ShareConfig;
import org.appdevforall.k2go.sync.transport.NetworkInterfaces;
import org.appdevforall.k2go.sync.transport.TransportEngine;
import org.appdevforall.k2go.sync.transport.WifiNetworkBinder;
import org.appdevforall.k2go.util.AppExecutors;

import java.io.File;

public class SyncStateViewModel extends ViewModel {

    private static final String TAG = "IIAB-SyncStateVM";

    // ADFA-4960: process-scoped (was per-ViewModel) so an in-flight clone survives the Activity being
    // finished (e.g. the user swipes the app away). The transport's native rsync child is kept alive by
    // CloneShareService; making it per-ViewModel meant onCleared() below killed it on every swipe.
    private static volatile TransportEngine transport;
    // K2GO-576: the receive pull, over Wi-Fi and the cable. Process-scoped for the same reason.
    private static volatile ChunkedPull pull;
    // K2GO-576: {Wi-Fi, cable} bytes per second of the running pull, for the link rows.
    private static final androidx.lifecycle.MutableLiveData<long[]> pathRates = new androidx.lifecycle.MutableLiveData<>();

    public androidx.lifecycle.LiveData<long[]> pathRates() { return pathRates; }

    // ADFA-4492 step 4: the pre-transfer probe + dry-run run here (Activity-scoped), not in the
    // fragment, so a theme toggle during the sondeo no longer drops it. The fragment kicks it via
    // startProbe() and reacts to the phases published on SyncProgressRepository; the chosen
    // credentials/destination are kept here so the re-bound fragment can start the transfer.
    private volatile SyncHandshakeHelper.SyncCredentials pendingCreds;   // read by the probe thread
    private File pendingDestDir;
    private long pendingBytes; // ADFA-5160: dry-run bytes-to-transfer, the transfer progress denominator
    private Context appContext; // application context, for releasing the network binding

    /** The single transport instance for this Activity; created lazily, reused across recreations. */
    public TransportEngine getTransport() {
        // ADFA-4960 (review): the field is now process-global and reachable from the main thread and a
        // probe's IO thread, so guard the lazy init (double-checked, field is volatile) to never build
        // two RsyncManager instances that would leak a stray rsync child a later stop() can't reach.
        TransportEngine t = transport;
        if (t == null) {
            synchronized (SyncStateViewModel.class) {
                t = transport;
                if (t == null) { t = new RsyncManager(); transport = t; }
            }
        }
        return t;
    }

    public SyncHandshakeHelper.SyncCredentials getPendingCreds() { return pendingCreds; }

    public File getPendingDestDir() { return pendingDestDir; }

    /** ADFA-5160: the dry-run's bytes-to-transfer (0 = not yet calculated), used as the transfer
     *  progress denominator so the bar climbs a fixed total instead of rsync's growing estimate. */
    public long getPendingBytes() { return pendingBytes; }

    /**
     * Reachability probe + rsync dry-run, off the fragment. Publishes CONNECTING -> CALCULATING ->
     * CONFIRM (ready, with size) or ABORTED (unreachable / not enough space / dry-run error). The
     * dry-run process lives in this Activity-scoped transport, so it survives a recreation.
     */
    public void startProbe(Context appCtx, ShareConfig shareConfig, SyncHandshakeHelper.SyncCredentials creds) {
        this.pendingCreds = creds;
        this.pendingDestDir = null;
        this.pendingBytes = 0L;
        this.appContext = appCtx.getApplicationContext();
        final SyncProgressRepository repo = SyncProgressRepository.get();
        repo.postConnecting();

        // K2GO-561: our own hotspot shares the sender's AP address (192.168.49.1), so the pull would
        // reach this phone. Stop it (same guard as Content Exchange receive, K2GO-376).
        LocalHotspotManager.get().stop();

        AppExecutors.get().io().execute(() -> {
            // The p2p0 address goes away a moment after the group is removed. ~12 s cap.
            for (int i = 0; i < 24 && NetworkInterfaces.isLocalAddress(creds.ip); i++) {
                try { Thread.sleep(500); } catch (InterruptedException e) { return; }
            }
            // Cancelled, or a newer scan replaced this probe, while waiting. Not the repo phase: it is
            // posted async, so this thread can still read the IDLE before CONNECTING.
            if (pendingCreds != creds) return;
            // ADFA-4496: pin this app's sockets to the local network that reaches the host, so the probe
            // does not fail when the only network (Wi-Fi/hotspot) is flagged "no internet" and Android
            // gives the app no default network. The rsync runs have their own SenderRoute (K2GO-661).
            WifiNetworkBinder.bindToHostNetwork(appCtx, creds.ip);

            // A pull start is its own run of checks: it may use one direct-link repair (K2GO-587).
            SenderReach.Result reach = SenderReach.connect(appCtx, creds.ip, creds.port, 2000, false);
            boolean reachable = reach.answers;
            if (!reachable) Log.w(TAG, "Reachability probe to " + creds.ip + ":" + creds.port + " failed: " + reach.why);
            // K2GO-576: no Wi-Fi path, but a cable link: the dry-run goes over the cable.
            String probeHost = creds.ip;
            int probePort = creds.port;
            int cablePort = CableSession.get().relayPort();
            if (!reachable && cablePort > 0) {
                probeHost = "127.0.0.1";
                probePort = cablePort;
                reachable = true;
            }

            if (!reachable) {
                repo.postAborted(appCtx.getString(R.string.sync_dialog_conn_failed_title),
                        appCtx.getString(R.string.sync_dialog_conn_failed_msg, creds.ip));
                return;
            }

            File destDir = SystemStateEvaluator.rootfsDir(appCtx);
            if (!destDir.exists()) destDir.mkdirs();
            pendingDestDir = destDir;
            repo.postCalculating();

            getTransport().calculateTransferPlan(appCtx, shareConfig, probeHost, probePort,
                    creds.user, creds.pass, destDir.getAbsolutePath(),
                    new TransportEngine.DryRunListener() {
                        @Override
                        public void onCalculated(long bytesToTransfer) {
                            pendingBytes = bytesToTransfer; // ADFA-5160: denominator for the transfer bar
                            double gigabytes = bytesToTransfer / (1024.0 * 1024.0 * 1024.0);
                            // ADFA-5105: one margin (StorageGuard) on the real write target (StorageProbe),
                            // not a second -5 GB copy. Clone-receive overwrites the library, so refuse on
                            // UNKNOWN free space too (anything but FITS).
                            Long freeBytes = org.appdevforall.k2go.storage.StorageProbe.freeBytes(appCtx);
                            if (org.appdevforall.k2go.storage.StorageGuard.evaluate(freeBytes, bytesToTransfer)
                                    != org.appdevforall.k2go.storage.StorageGuard.Verdict.FITS) {
                                double freeSpaceGb = (freeBytes == null ? 0.0 : freeBytes)
                                        / (1024.0 * 1024.0 * 1024.0);
                                repo.postAborted(appCtx.getString(R.string.sync_error_storage_title),
                                        appCtx.getString(R.string.sync_error_storage_msg, gigabytes, freeSpaceGb));
                                return;
                            }
                            String[] listing = destDir.list();
                            String title = (listing != null && listing.length > 0)
                                    ? appCtx.getString(R.string.sync_title_update)
                                    : appCtx.getString(R.string.sync_title_install);
                            repo.postConfirm(title, appCtx.getString(R.string.sync_msg_confirm_transfer, gigabytes));
                        }

                        @Override
                        public void onError(String error) {
                            // K2GO-481: the error already names the cause in a whole sentence.
                            repo.postAborted(appCtx.getString(R.string.sync_error_calc_title), error);
                        }
                    });
        });
    }

    /**
     * K2GO-576: starts the receive pull on every live path. Wi-Fi and the cable each join whenever
     * they reach the sender, also in the middle of the copy.
     */
    public void startPull(Context appCtx, ShareConfig shareConfig, SyncHandshakeHelper.SyncCredentials creds,
                          String destDir, TransportEngine.SyncListener listener) {
        stopPull();
        ChunkedPull p = new ChunkedPull(appCtx, shareConfig, creds.user, creds.pass, creds.copyId, destDir,
                new ChunkedPull.Paths() {
                    @Override public String wifiHost() { return creds.ip; }
                    @Override public int wifiPort() { return creds.port; }
                    @Override public int cablePort() { return CableSession.get().relayPort(); }
                    @Override public boolean senderStopped() { return CableSession.get().senderStopped(); }
                    @Override public boolean ownWifiOn() {
                        WifiManager wm = (WifiManager) appCtx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                        return wm != null && wm.isWifiEnabled();
                    }
                    @Override public void onRates(long wifiBps, long cableBps) {
                        pathRates.postValue(wifiBps < 0 ? null : new long[]{wifiBps, cableBps});
                    }
                }, listener);
        pull = p;
        p.start();
    }

    /** K2GO-576: stops the receive pull and its rsync runs; safe to call repeatedly. */
    public void stopPull() {
        ChunkedPull p = pull;
        pull = null;
        if (p != null) p.stop();
        pathRates.postValue(null);
    }

    /** Release the network binding put in place for a receive (ADFA-4496); safe to call repeatedly. */
    public void releaseNetwork() {
        if (appContext != null) WifiNetworkBinder.unbind(appContext);
    }

    /** K2GO-584: the copy finished; its sender is not the sender of the next scan. */
    public void pairingDone() {
        pendingCreds = null;
    }

    /** User declined the transfer (or cancelled mid-probe): stop any dry-run and reset. */
    public void cancelProbe() {
        pendingCreds = null;   // a probe still waiting for the hotspot to go away bails out
        if (transport != null) transport.stop();
        releaseNetwork();
        SyncProgressRepository.get().postIdle();
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        // ADFA-4960: do NOT tear down an in-flight clone when the Activity finishes (e.g. the user
        // swipes the app away). The transport + its native rsync child are process-scoped and kept
        // alive by CloneShareService; stopping them here is exactly what cut a transfer on swipe. Only
        // clean up when nothing is running (send session idle AND no receive in flight).
        if (org.appdevforall.k2go.redesign.CloneSendSession.isActive()
                || SyncProgressRepository.get().isActive()) return;
        releaseNetwork();
        if (transport != null) {
            transport.stop();
            transport = null;
        }
    }
}
