/*
 * ============================================================================
 * Name        : PhyphoxDownloadService.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-668. Foreground shell for the phyphox "Update phyphox" job on the durable job engine
 *               (a single-item session, type "phyphox"). The generic service behavior lives in
 *               ContentDownloadServiceBase; this subclass gives only the module bits. The work runs
 *               on the box: fetch_phyphox.py of the phyphox role gets the newest F-Droid version.
 * ============================================================================
 */
package org.appdevforall.k2go.phyphox.presentation;

import android.content.Context;
import android.content.Intent;

import androidx.core.content.ContextCompat;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.redesign.ContentDownloadServiceBase;
import org.appdevforall.k2go.redesign.ContentDownloadSession;
import org.json.JSONArray;
import org.json.JSONObject;

public final class PhyphoxDownloadService extends ContentDownloadServiceBase {

    private static final String CHANNEL_ID = "phyphox_download_channel";
    private static final int NOTIFICATION_ID = org.appdevforall.k2go.notifications.NotificationIds.PHYPHOX_DOWNLOAD;

    public static final String ACTION_START = "org.appdevforall.k2go.PHYPHOX_DOWNLOAD_START";
    public static final String ACTION_PAUSE = "org.appdevforall.k2go.PHYPHOX_DOWNLOAD_PAUSE";
    public static final String ACTION_RESUME = "org.appdevforall.k2go.PHYPHOX_DOWNLOAD_RESUME";
    public static final String ACTION_CANCEL = "org.appdevforall.k2go.PHYPHOX_DOWNLOAD_CANCEL";
    public static final String ACTION_RETRY = "org.appdevforall.k2go.PHYPHOX_DOWNLOAD_RETRY";

    // The box runner asks F-Droid itself and ignores the job items, so a single sentinel satisfies
    // POST /phyphox/download (which requires a non-empty items/ids).
    private static final String SENTINEL = "phyphox";

    private static final ContentDownloadSession SESSION = new ContentDownloadSession("phyphox");

    /** Adapts to the session listener; the UI passes {@code this::render}. */
    public interface Listener { void onUpdate(); }

    // ---- static API the UI observes (delegates to the shared session) --------------------------
    public static boolean isRunning() { return SESSION.isRunning(); }
    public static boolean isPaused() { return SESSION.isPaused(); }
    public static boolean hasSession() { return SESSION.hasSession(); }
    public static boolean isComplete() { return SESSION.isComplete(); }
    public static boolean hasFailed() { return SESSION.hasFailed(); }
    public static int percent() { return SESSION.percent(); }
    public static long speed() { return SESSION.speed(); }
    public static long etaSeconds() { return SESSION.eta(); }
    public static boolean lastWasUpToDate() { return SESSION.lastWasUpToDate(); }
    public static String currentDetail() { return SESSION.currentDetail(); }
    public static long bytesDone() { return SESSION.bytesDone(); }
    public static long bytesTotal() { return SESSION.bytesTotal(); }
    public static String jobId() { return SESSION.jobId(); }
    public static String type() { return SESSION.type(); }
    public static int reconnectAttempt() { return SESSION.reconnectAttempt(); }
    public static int reconnectTotal() { return SESSION.reconnectTotal(); }
    public static void setListener(Listener l) { SESSION.setListener(l == null ? null : l::onUpdate); }

    public static void start(Context ctx) { send(ctx, ACTION_START); }
    public static void pause(Context ctx) { if (SESSION.isRunning()) send(ctx, ACTION_PAUSE); }
    public static void resume(Context ctx) { send(ctx, ACTION_RESUME); }
    public static void cancel(Context ctx) { send(ctx, ACTION_CANCEL); }

    /** Re-queue the failed item and resume (the box runs the updater again). */
    public static void retry(Context ctx) {
        if (SESSION.requeueFailed() && !SESSION.isRunning()) send(ctx, ACTION_RETRY);
    }

    public static void finishSession() { SESSION.purge(); }

    private static void send(Context ctx, String action) {
        ContextCompat.startForegroundService(ctx,
                new Intent(ctx, PhyphoxDownloadService.class).setAction(action));
    }

    // ---- per-module hooks for ContentDownloadServiceBase ---------------------------------------
    @Override protected ContentDownloadSession session() { return SESSION; }
    @Override protected int notificationId() { return NOTIFICATION_ID; }
    @Override protected String channelId() { return CHANNEL_ID; }
    @Override protected String channelName() { return getString(R.string.k2go_card_phyphox); }
    @Override protected String notifTitle() { return getString(R.string.k2go_phyphox_updating); }
    @Override protected String notifText() { return getString(R.string.k2go_card_phyphox); }
    @Override protected String actionPause() { return ACTION_PAUSE; }
    @Override protected String actionResume() { return ACTION_RESUME; }
    @Override protected String actionCancel() { return ACTION_CANCEL; }
    @Override protected String actionRetry() { return ACTION_RETRY; }

    @Override
    protected void beginFromIntent(Intent intent) {
        String[] keys = { "phyphox" };
        String[] labels = { getString(R.string.k2go_card_phyphox) };
        long[] sizes = { 0L };   // count-based: the UI shows the item percent directly
        JSONObject[] bodies = new JSONObject[1];
        try { bodies[0] = new JSONObject().put("ids", new JSONArray().put(SENTINEL)); }
        catch (Exception e) { bodies[0] = new JSONObject(); }
        SESSION.begin(keys, labels, sizes, bodies);
    }
}
