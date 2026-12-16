/*
 * ============================================================================
 * Name        : InstallProgressRepository.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : App-scoped, observable single source of truth for the rootfs
 *               install pipeline's progress. Being process-scoped (not tied to a
 *               Fragment/Activity), the UI re-binds to the current InstallState
 *               after a configuration-change recreation (e.g. theme toggle) and
 *               after backgrounding. The foreground InstallService is the writer;
 *               the install UI is the reader. (ADFA-4474.)
 * ============================================================================
 */
package org.appdevforall.k2go.install.presentation;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

public final class InstallProgressRepository {

    private static final InstallProgressRepository INSTANCE = new InstallProgressRepository();

    public static InstallProgressRepository get() {
        return INSTANCE;
    }

    private final MutableLiveData<InstallState> state = new MutableLiveData<>(InstallState.idle());
    private long seq = 0L;
    private long takenSuccessSeq = 0L;   // see takeSuccess()
    // Which operation the upcoming posts belong to (ADFA-4476). Install and reset are
    // mutually exclusive (both gated by isRunning()), so one field is enough: the
    // service stamps it via beginInstall()/beginReset() before posting.
    private volatile InstallState.Op currentOp = InstallState.Op.INSTALL;

    private InstallProgressRepository() {
    }

    /** Marks the upcoming posts as belonging to the install pipeline. */
    public void beginInstall() { currentOp = InstallState.Op.INSTALL; }

    /** Marks the upcoming posts as belonging to the scratch-reset pipeline. */
    public void beginReset() { currentOp = InstallState.Op.RESET; }

    /** ADFA-5011: marks the upcoming posts as belonging to a dash-node REST-core rebuild. */
    public void beginRebuild() { currentOp = InstallState.Op.REBUILD; }

    /** The operation the current state belongs to (INSTALL when idle). */
    public InstallState.Op currentOp() { return current().op; }

    public LiveData<InstallState> state() {
        return state;
    }

    public InstallState current() {
        InstallState s = state.getValue();
        return s != null ? s : InstallState.idle();
    }

    /** True while a (non-terminal) install is in flight. Single source of truth. */
    public boolean isRunning() {
        return current().isRunning();
    }

    // All posts are thread-safe (callable from the aria2 / proot worker threads).
    public void postDownloading(int percent, String speed) { post(InstallState.downloading(percent, speed)); }
    /** ADFA-4895: the rate and our own estimate, together. */
    public void postDownloading(int percent, String speed, String eta) { post(InstallState.downloading(percent, speed, eta)); }
    public void postExtracting(String message)             { post(InstallState.extracting(message)); }
    public void postExtracting(int percent, String message) { post(InstallState.extracting(percent, message)); }
    // ADFA-5118: unified verify+extract bar — determinate progress with an ETA for both passes.
    public void postVerifying(int percent, String message, String eta)  { post(InstallState.verifying(percent, message, eta)); }
    public void postExtracting(int percent, String message, String eta) { post(InstallState.extracting(percent, message, eta)); }
    /** ADFA-5119: stopped by the user; the partial file and the decision are kept. */
    public void postPaused(int percent)                     { post(InstallState.paused(percent)); }
    /** ADFA-5119: abandoned by the user, residue already removed. A choice, not a failure. */
    public void postCancelled()                             { post(InstallState.cancelled()); }
    /** ADFA-5119: downloading, carrying a note that owns the status line (the attempt counter). */
    public void postDownloading(int percent, String speed, String eta, String note) { post(InstallState.downloading(percent, speed, eta, note)); }
    /** ADFA-5119: an automatic retry in flight — still DOWNLOADING, with "Retry N of M". */
    public void postRetrying(int percent, String message) { post(InstallState.retrying(percent, message)); }
    /** ADFA-5119: stopped on its own and able to continue; {@code message} says what happened. */
    public void postSoftFailed(int percent, String message) { post(InstallState.softFailed(percent, message)); }
    public void postProvisioning(String message)           { post(InstallState.provisioning(message)); }
    public void postSuccess()                               { post(InstallState.success()); }
    public void postFailed(String message)                  { post(InstallState.failed(message)); }
    public void postIdle()                                  { post(InstallState.idle()); }

    /**
     * True one time for each SUCCESS (K2GO-648). The state stays SUCCESS until the next run, so every
     * new LibraryActivity sees it again; only the first one opens the screen that gets the chosen content.
     */
    public synchronized boolean takeSuccess(InstallState s) {
        if (s.phase != InstallState.Phase.SUCCESS || s.seq == takenSuccessSeq) return false;
        takenSuccessSeq = s.seq;
        return true;
    }

    private synchronized void post(InstallState s) {
        state.postValue(s.withOp(currentOp).withSeq(++seq));
    }
}
