/*
 * ============================================================================
 * Name        : PhyphoxUpdater.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-668. The phyphox adapter for the shared ContentUpdaterView ("Update phyphox" in
 *               Settings > Module management): a thin delegate over PhyphoxDownloadService plus the
 *               strings. The updater UX (internet check, mobile-data consent, progress, pause, resume,
 *               cancel, retry) lives in ContentUpdaterView.
 * ============================================================================
 */
package org.appdevforall.k2go.phyphox.presentation;

import android.content.Context;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.redesign.ContentUpdater;

public final class PhyphoxUpdater implements ContentUpdater {

    public static final PhyphoxUpdater INSTANCE = new PhyphoxUpdater();

    private PhyphoxUpdater() {}

    @Override public void start(Context ctx) { PhyphoxDownloadService.start(ctx); }
    @Override public void pause(Context ctx) { PhyphoxDownloadService.pause(ctx); }
    @Override public void resume(Context ctx) { PhyphoxDownloadService.resume(ctx); }
    @Override public void cancel(Context ctx) { PhyphoxDownloadService.cancel(ctx); }
    @Override public void retry(Context ctx) { PhyphoxDownloadService.retry(ctx); }
    @Override public void finishSession() { PhyphoxDownloadService.finishSession(); }

    @Override public void setListener(Runnable onUpdate) {
        PhyphoxDownloadService.Listener l = onUpdate == null ? null : onUpdate::run;
        PhyphoxDownloadService.setListener(l);
    }

    @Override public boolean isRunning() { return PhyphoxDownloadService.isRunning(); }
    @Override public boolean isPaused() { return PhyphoxDownloadService.isPaused(); }
    @Override public boolean hasSession() { return PhyphoxDownloadService.hasSession(); }
    @Override public boolean isComplete() { return PhyphoxDownloadService.isComplete(); }
    @Override public boolean hasFailed() { return PhyphoxDownloadService.hasFailed(); }
    @Override public int percent() { return PhyphoxDownloadService.percent(); }
    @Override public long speed() { return PhyphoxDownloadService.speed(); }
    @Override public long etaSeconds() { return PhyphoxDownloadService.etaSeconds(); }
    @Override public int reconnectAttempt() { return PhyphoxDownloadService.reconnectAttempt(); }
    @Override public int reconnectTotal() { return PhyphoxDownloadService.reconnectTotal(); }
    @Override public boolean lastWasUpToDate() { return PhyphoxDownloadService.lastWasUpToDate(); }
    @Override public String currentDetail() { return PhyphoxDownloadService.currentDetail(); }
    // K2GO-682: the size before an update on mobile data, the bytes line, and the job log.
    @Override public String restType() { return PhyphoxDownloadService.type(); }
    @Override public long bytesDone() { return PhyphoxDownloadService.bytesDone(); }
    @Override public long bytesTotal() { return PhyphoxDownloadService.bytesTotal(); }
    @Override public String jobId() { return PhyphoxDownloadService.jobId(); }

    // Pause stops the updater on the box; resume runs it again (the file in progress starts again).
    @Override public boolean supportsPauseResume() { return true; }
    // The box gives the speed, and the time left once it knows the size of both files (dash-node 1.7.5).
    @Override public boolean supportsSpeedEta() { return true; }

    @Override public int titleRes() { return R.string.k2go_phyphox_updating; }
    @Override public String dashNodeRequirement() {
        return org.appdevforall.k2go.dependency.domain.DashNodeRequirement.PHYPHOX_UPDATE;
    }
    @Override public int doneRes() { return R.string.k2go_phyphox_update_done; }
    @Override public int upToDateRes() { return R.string.k2go_phyphox_update_up_to_date; }
    @Override public int failedRes() { return R.string.k2go_phyphox_update_failed; }
    @Override public int cancelledRes() { return R.string.k2go_phyphox_update_cancelled; }
}
