/*
 * ============================================================================
 * Name        : ContentShareService.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-376. Sender foreground service for granular wireless Share. Over the current
 *               content-manager selection it opens a scoped share session on the LOCAL conex-core
 *               (loopback), holds the gate open with CPU + Wi-Fi locks, and on teardown closes the
 *               gate (DELETE) and gives back the share's hold on the hotspot. The share screen takes
 *               that hold only when the user picks Hotspot (K2GO-577). It copies NO bytes: the
 *               receiver pulls from conex-core. The invite/QR fragment observes SESSION.
 * ============================================================================
 */
package org.appdevforall.k2go.contentexchange.presentation;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.contentexchange.data.ConexCoreDataSource;
import org.appdevforall.k2go.contentexchange.domain.ItemRef;
import org.appdevforall.k2go.contentexchange.domain.ShareProgress;
import org.appdevforall.k2go.hotspot.LocalHotspotManager;
import org.appdevforall.k2go.hotspot.domain.HotspotHolders;
import org.appdevforall.k2go.notifications.NotificationIds;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class ContentShareService extends Service {

    public static final String ACTION_START = "org.appdevforall.k2go.CONTENT_SHARE_START";
    public static final String ACTION_CANCEL = "org.appdevforall.k2go.CONTENT_SHARE_CANCEL";

    public static final String EXTRA_APPS = "apps";
    public static final String EXTRA_LOCAL_REFS = "localRefs";
    public static final String EXTRA_TOTAL_BYTES = "totalBytes";

    private static final String CHANNEL_ID = "content_share_channel";
    private static final int NOTIFICATION_ID = NotificationIds.CONTENT_SHARE;

    /** The single run state the invite/QR fragment observes. */
    private static final ShareSession SESSION = new ShareSession();

    static ShareSession session() {
        return SESSION;
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    /** K2GO-577: polls the receiver's progress while the session is open. Stopped when the share
     *  ends, when the box cannot report progress, and in onDestroy. */
    private final ScheduledExecutorService poller = Executors.newSingleThreadScheduledExecutor();
    private final ConexCoreDataSource core = new ConexCoreDataSource();
    private static final long POLL_MS = 1000L;
    private int lastNotifiedPercent = -1;

    // The open session on the local conex-core, held so onDestroy can close the gate. Set by the worker.
    private volatile String sessionId;
    private volatile String token;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    // ---- static control surface (the fragment calls these) -------------------------------------

    public static void start(Context ctx, ItemRef[] refs, long totalBytes) {
        String[] apps = new String[refs.length];
        String[] locals = new String[refs.length];
        for (int i = 0; i < refs.length; i++) {
            apps[i] = refs[i].app();
            locals[i] = refs[i].localRef();
        }
        Intent i = new Intent(ctx, ContentShareService.class).setAction(ACTION_START)
                .putExtra(EXTRA_APPS, apps)
                .putExtra(EXTRA_LOCAL_REFS, locals)
                .putExtra(EXTRA_TOTAL_BYTES, totalBytes);
        ContextCompat.startForegroundService(ctx, i);
    }

    /**
     * Leave the share screen. An ended share already stopped the service, so only the result is
     * cleared; a live one is cancelled (K2GO-577).
     */
    public static void dismiss(Context ctx) {
        if (SESSION.isEnded()) {
            SESSION.clear();
        } else {
            cancel(ctx);
        }
    }

    /** Stop sharing (the user's "Done"/"Stop", and the notification action): closes the gate and the
     *  hotspot in onDestroy. */
    public static void cancel(Context ctx) {
        ContextCompat.startForegroundService(ctx,
                new Intent(ctx, ContentShareService.class).setAction(ACTION_CANCEL));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;

        if (ACTION_CANCEL.equals(action)) {
            // Satisfy the FGS start-foreground obligation (a fresh instance may handle this), then tear
            // down. onDestroy closes the gate and stops the hotspot.
            startForeground(NOTIFICATION_ID, buildNotification());
            SESSION.clear();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        // A sticky restart after a process kill delivers a null intent. The session died with the process
        // and there is nothing to resume; do not re-hold locks for a dead share. The app start removes a
        // Wi-Fi Direct group that stayed up (LeftoverGroupCleaner, K2GO-545).
        if (intent == null && !SESSION.hasSession()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        if (SESSION.isEnded()) {
            SESSION.clear();   // an ended result left on screen: this start is a new share
        }
        if (SESSION.hasSession()) {
            // A duplicate start while a share is live. This onStartCommand may come from
            // startForegroundService, so honor the FGS start obligation before ignoring it; the
            // fragment shows the running share.
            startForeground(NOTIFICATION_ID, buildNotification());
            return START_STICKY;
        }

        // START: a fresh share over the intent's selection.
        final ItemRef[] refs = readRefs(intent);
        if (refs.length == 0) {
            stopSelf();
            return START_NOT_STICKY;
        }
        SESSION.beginPreparing(refs.length, intent.getLongExtra(EXTRA_TOTAL_BYTES, 0L));
        startForeground(NOTIFICATION_ID, buildNotification());
        acquireHardwareLocks();
        // No hotspot here: the share screen holds it only while the user picks Hotspot (K2GO-577).
        worker.execute(() -> openSession(refs));
        // START_STICKY (like CloneShareService): keep the process at foreground priority so the
        // process-bound hotspot and the live stream survive backgrounding and Doze.
        return START_STICKY;
    }

    // ---- the run -------------------------------------------------------------------------------

    /** Open the scoped share session on the local conex-core and publish the invite. Copies no bytes. */
    private void openSession(ItemRef[] refs) {
        List<ItemRef> items = new ArrayList<>();
        for (ItemRef ref : refs) {
            items.add(ref);
        }
        try {
            ConexCoreDataSource.ShareCreated created = new ConexCoreDataSource().postShareCreate(items);
            if (created.sessionId.isEmpty() || created.token.isEmpty() || created.manifestUrl.isEmpty()) {
                SESSION.fail(getString(R.string.k2go_cx_share_error));
                return;
            }
            // Store before publishing, so a teardown that races the publish still has the id to close.
            this.sessionId = created.sessionId;
            this.token = created.token;
            SESSION.setReady(created.sessionId, created.token, created.manifestUrl);
            poller.scheduleWithFixedDelay(this::pollProgress, POLL_MS, POLL_MS, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            SESSION.fail(getString(R.string.k2go_cx_share_error));
        }
    }

    /**
     * One poll of the receiver's progress (K2GO-577). A transport blip is ignored (the next poll
     * retries). A box without the progress route stops the polling; an ended share stops the
     * service, which releases the locks and the hotspot, and the screen keeps the result.
     */
    private void pollProgress() {
        final String id = sessionId;
        final String tok = token;
        if (id == null || tok == null || !SESSION.hasSession()) {
            return;
        }
        ShareProgress p;
        try {
            p = core.getShareProgress(id, tok);
        } catch (Exception e) {
            return;
        }
        if (p == null) {
            poller.shutdown();
            return;
        }
        SESSION.setProgress(p);
        if (p.isEnded()) {
            poller.shutdown();
            // Leave a plain notification with the result, so a sender in another app learns it.
            stopForeground(STOP_FOREGROUND_DETACH);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.notify(NOTIFICATION_ID, new NotificationCompat.Builder(this, CHANNEL_ID)
                        .setContentTitle(getString(R.string.k2go_cx_share_notif_title))
                        .setContentText(getString(ShareSession.endedMessage(p)))
                        .setSmallIcon(R.drawable.ic_stat_k2go)
                        .setAutoCancel(true)
                        .build());
            }
            stopSelf();
            return;
        }
        if (p.hasActivity()) {
            int percent = p.percent(SESSION.totalBytes(), SESSION.itemCount());
            if (percent != lastNotifiedPercent) {
                lastNotifiedPercent = percent;
                NotificationManager nm = getSystemService(NotificationManager.class);
                if (nm != null) {
                    nm.notify(NOTIFICATION_ID, buildNotification(
                            getString(R.string.k2go_cx_export_overall_fmt, percent)));
                }
            }
        }
    }

    private void acquireHardwareLocks() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "IIAB:ContentShareWakeLock");
            wakeLock.acquire();
        }
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null && wifiLock == null) {
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "IIAB:ContentShareWifiLock");
            wifiLock.acquire();
        }
    }

    private void releaseHardwareLocks() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        wakeLock = null;
        if (wifiLock != null && wifiLock.isHeld()) {
            wifiLock.release();
        }
        wifiLock = null;
    }

    @Override
    public void onDestroy() {
        releaseHardwareLocks();
        // Shared singleton: the hotspot stops only when no other feature holds it (K2GO-561).
        LocalHotspotManager.get().release(HotspotHolders.Holder.CONTENT_SHARE);
        // Close the gate (the app-side closer, ADR "Pillar Share"). Off the main thread; the process
        // usually outlives this service (the app is still open). A rare race where the id is not stored
        // yet, or a process kill, is covered by conex-core's safety cap and the receiver's complete.
        final String id = sessionId;
        final String tok = token;
        if (id != null && tok != null) {
            new Thread(() -> {
                try {
                    new ConexCoreDataSource().deleteShare(id, tok);
                } catch (Exception ignored) {
                    // best-effort close; conex-core's safety cap reclaims an abandoned session
                }
            }, "content-share-close").start();
        }
        worker.shutdownNow();
        poller.shutdownNow();
        super.onDestroy();
    }

    // ---- helpers -------------------------------------------------------------------------------

    private static ItemRef[] readRefs(Intent intent) {
        if (intent == null) {
            return new ItemRef[0];
        }
        String[] apps = intent.getStringArrayExtra(EXTRA_APPS);
        String[] locals = intent.getStringArrayExtra(EXTRA_LOCAL_REFS);
        if (apps == null || locals == null || apps.length != locals.length) {
            return new ItemRef[0];
        }
        ItemRef[] refs = new ItemRef[apps.length];
        for (int i = 0; i < apps.length; i++) {
            refs[i] = new ItemRef(apps[i], locals[i]);
        }
        return refs;
    }

    // ---- notification --------------------------------------------------------------------------

    private Notification buildNotification() {
        return buildNotification(getString(R.string.k2go_cx_share_notif_open));
    }

    private Notification buildNotification(String text) {
        Intent cancel = new Intent(this, ContentShareService.class).setAction(ACTION_CANCEL);
        PendingIntent cancelIntent = PendingIntent.getService(this, 1, cancel,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.k2go_cx_share_notif_title))
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_stat_k2go)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOnlyAlertOnce(true)
                .addAction(0, getString(R.string.k2go_cx_share_stop), cancelIntent)
                .build();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, getString(R.string.k2go_cx_share_channel_name),
                    NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }
}
