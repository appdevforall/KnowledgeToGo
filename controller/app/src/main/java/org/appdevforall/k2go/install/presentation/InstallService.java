/*
 * ============================================================================
 * Name        : InstallService.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Foreground Service that owns the rootfs install pipeline
 *               (optional wipe -> aria2 download -> tar extract -> chmod ->
 *               companion data: Kiwix + maps Ansible -> finish). Being a
 *               Service, it is independent of the Fragment/Activity lifecycle,
 *               so the install survives a configuration-change recreation
 *               (e.g. the dark/light theme toggle) and app backgrounding.
 *
 *               Progress is published to InstallProgressRepository (the UI
 *               observes it and re-binds after any recreation). Per-line
 *               Ansible/Kiwix output is broadcast (ACTION_INSTALL_LOG) so the
 *               in-app log panel can show it while the screen is open; when the
 *               screen is closed the lines still go to logcat. The service runs
 *               foreground with its own wake/Wi-Fi locks and a progress
 *               notification that offers Cancel. ADFA-4474 (PR2).
 * ============================================================================
 */
package org.appdevforall.k2go.install.presentation;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import androidx.lifecycle.Observer;

import org.appdevforall.k2go.Aria2Manager;
import org.appdevforall.k2go.InstallationPlanner;
import org.appdevforall.k2go.ModuleRegistry;
import org.appdevforall.k2go.PRootEngine;
import org.appdevforall.k2go.R;
import org.appdevforall.k2go.SystemStateEvaluator;
import org.appdevforall.k2go.TarExtractor;
import org.appdevforall.k2go.util.ProcessRunner;
import org.appdevforall.k2go.deploy.domain.ModuleName;
import org.appdevforall.k2go.download.domain.DownloadRetryPolicy;
import org.appdevforall.k2go.install.data.InstallStateStore;
import org.appdevforall.k2go.install.domain.AnsibleRunOutcome;
import org.appdevforall.k2go.install.domain.ForgejoBinaryPin;
import org.appdevforall.k2go.sync.transport.NetworkStateLiveData;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.Locale;

public final class InstallService extends Service {

    private static final String TAG = "IIAB-InstallService";
    // K2GO-436: the channel, the notification ids and the notification builders live in InstallNotifications.

    public static final String ACTION_START = "org.iiab.controller.INSTALL_START";
    public static final String ACTION_CANCEL = "org.iiab.controller.INSTALL_CANCEL";
    /** ADFA-5119: stop the transfer, keep the partial file and the tier/wishlist decision. */
    public static final String ACTION_PAUSE = "org.iiab.controller.INSTALL_PAUSE";
    /** ADFA-5119: pick the paused transfer back up from its control file. */
    public static final String ACTION_RESUME = "org.iiab.controller.INSTALL_RESUME";
    /**
     * ADFA-5119: somebody is looking at the screen — stop the clock on the held window.
     *
     * <p>Sent by the gate on the first touch while the download is held. The service cannot observe
     * this for itself: presence is a UI fact, and the phase it decides is a service fact, so the fact
     * travels and the decision stays where the state lives.
     */
    public static final String ACTION_USER_PRESENT = "org.iiab.controller.INSTALL_USER_PRESENT";
    /** ADFA-5119: the screen went away — start the held window again, presence has expired. */
    public static final String ACTION_USER_ABSENT = "org.iiab.controller.INSTALL_USER_ABSENT";
    // Per-module install queue (ADFA-4476 slice 3): distinct from the rootfs ACTION_START.
    public static final String ACTION_START_MODULES = "org.iiab.controller.INSTALL_START_MODULES";
    /** ADFA-5011: rebuild the dash-node REST core in place (no rootfs rebuild). Reuses this service's
     *  guard/foreground/status-window so the op can't be killed mid-rebuild. */
    public static final String ACTION_REBUILD_DASHBOARD = "org.iiab.controller.REBUILD_DASHBOARD";

    // Broadcast of per-line provisioning output (best-effort in-app log).
    public static final String ACTION_INSTALL_LOG = "org.iiab.controller.INSTALL_LOG";
    public static final String EXTRA_LINE = "line";

    // Start extras (snapshotted at start; the pipeline never reads the live UI).
    public static final String EXTRA_TIER = "tier";              // InstallationPlanner.Tier.name()
    public static final String EXTRA_ARCH = "arch";              // termux arch, e.g. arm64-v8a
    public static final String EXTRA_REINSTALL = "reinstall";    // boolean: wipe existing rootfs first
    public static final String EXTRA_OVER_DAMAGED = "overDamaged"; // boolean: an earlier install or copy did not finish
    public static final String EXTRA_MODULES = "modules";        // String[]: module yamlBaseKeys to install

    // Which pipeline to run (ADFA-4476). Absent/"install" -> normal install; "reset" -> scratch reset.
    public static final String EXTRA_MODE = "mode";
    public static final String MODE_INSTALL = "install";
    public static final String MODE_RESET = "reset";

    // ADFA-4900: per-layer maps config carried with a module queue of {"maps"}. When present, the
    // "maps" module writes the full maps_* var set to local_vars (from the wizard selection) before
    // runrole, instead of the generic <key>_install/_enabled echo. Values are validated against a
    // fixed allowlist before interpolation (D2).
    public static final String EXTRA_MAPS_VECTOR = "mapsVector";   // nat-z8 | 11 | 14
    public static final String EXTRA_MAPS_SAT = "mapsSat";         // 7|9|11|13 | none
    public static final String EXTRA_MAPS_TERRAIN = "mapsTerrain"; // 7|8|9|10 | 0-none
    public static final String EXTRA_MAPS_SEARCH = "mapsSearch";   // boolean: static pop-1k-cities on/off

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    // ADFA-5119 (review): volatile, because doPause/doResume/doCancel read these on the main thread
    // while the pipeline threads assign them. The same reason `cancelled` and `stopRequest` are
    // volatile; leaving two of the four unmarked reads as a finished job.
    private volatile Aria2Manager aria2Manager;
    private PRootEngine prootEngine;
    /**
     * ADFA-5119 (review): the live extractor, so a cancellation can stop it.
     *
     * <p>It used to be created inline and dropped, and {@code stopExtraction()} had no caller
     * anywhere in the repo — so Cancel during an extract deleted the rootfs directory while tar was
     * still writing it, and the surviving tree was then adopted by the next install's
     * non-destructive guard. Exactly the failure the cleanup claims to prevent.
     */
    private volatile TarExtractor extractor;

    private volatile boolean cancelled = false;
    private volatile boolean finished = false;
    private volatile boolean started = false;

    // ADFA-4898 P4 / K2GO-393 (A4): movement-based stall detection. MODULE_STALL_MS surfaces a soft
    // "stalled" hint; MODULE_HARD_STALL_MS kills a hung runrole so it fails through to Retry.
    /** Generous, minute-scale: well above a quiet git-clone/apt phase, so a slow-but-alive install is
     *  never flagged. Above Freshness.STALE_MS (30s), which is tuned for ~1s-cadence REST polls. */
    private static final long MODULE_STALL_MS = 120_000L;
    /** K2GO-393 (A4): kill backstop, well above the soft hint so only a true forever-hang trips it. */
    private static final long MODULE_HARD_STALL_MS = 360_000L;
    private static final long MODULE_STALL_POLL_MS = 15_000L;
    private volatile long lastModuleMovementMs = 0L;   // stamped on a runrole output line OR write-dir growth
    private volatile long lastModuleDirSize = -1L;
    private volatile boolean moduleStallKilled = false; // K2GO-393 (A4): one-shot hard-stall kill per module
    private volatile int moduleStallGen = 0;           // K2GO-393 (A4): supersedes a kill queued for a prior run
    private Runnable moduleStallCheck;                 // main-thread poller; null when not watching

    /**
     * ADFA-5119: which kind of work is running, for the one question Cancel has to answer — does
     * abandoning it leave the device with no system (see {@code AbandonedInstall}).
     *
     * <p>Volatile because {@code doCancel()} reads it on the main thread while the pipeline threads
     * write it. It starts at {@code CONTENT}, the harmless answer, and is only ever narrowed to
     * {@code ROOTFS_BUILD} at the one point in the pipeline where it becomes certain that no usable
     * system is left — see {@link #startRootfsDownload()}.
     */
    /** ADFA-5119: how long a held download waits for a person before failing through to recovery. */
    private static final long HELD_WINDOW_MS = 60_000L;
    // ADFA-5119 / K2GO-436: the attempt budget and the backoff schedule (3s/6s/9s) live in
    // download.domain.DownloadRetryPolicy (MAX_ATTEMPTS + decide()).

    private volatile int softAttempts = 0;
    /**
     * The furthest this download has reached. The attempt budget refills only past it, so "we made
     * progress" means the transfer advanced, not that a rate was printed once.
     */
    private volatile long attemptFloorBytes = 0L;
    // volatile: documented main-thread-only, but teardown() cancels them from four worker threads.
    private volatile Runnable pendingRetry;
    private volatile Runnable heldExpiry;
    private volatile org.appdevforall.k2go.download.domain.Aria2Exit.Kind lastStopKind =
            org.appdevforall.k2go.download.domain.Aria2Exit.Kind.UNKNOWN;
    private final Handler heldHandler = new Handler(Looper.getMainLooper());

    /**
     * ADFA-4895: auto-resume a held download when a validated network returns, so recovery does not
     * depend on the user tapping Retry. Anchored to SOFTFAILED — an involuntary stop that can
     * continue — and never PAUSED, which is the user's own choice and must not be undone by a radio
     * event. This is the "a precondition changed" resume ADR-4893 allows (the network came back), as
     * opposed to retrying on a timer against unchanged conditions, which that ADR withdrew.
     *
     * <p>observeForever, not a lifecycle observe: the download lives in this foreground Service with
     * no UI guaranteed (it drops at 3 a.m. with the screen off), so the trigger must outlive any
     * Fragment. NetworkStateLiveData posts on the main thread, so the callback and the doResume() it
     * calls both run there, as doResume() already does from ACTION_RESUME. Removed in onDestroy() so
     * the app-scoped singleton never retains a destroyed service.
     */
    private final Observer<Long> networkResumeObserver = token -> onValidatedNetworkReturned();

    private volatile org.appdevforall.k2go.install.domain.AbandonedInstall.Work work =
            org.appdevforall.k2go.install.domain.AbandonedInstall.Work.CONTENT;

    // Snapshot of the start parameters.
    private InstallationPlanner.Tier tier;
    private String arch;
    private boolean reinstall;
    private boolean resetMode;


    // ADFA-4476 slice 3: per-module install queue state (module mode only).
    private boolean moduleMode;
    private java.util.Deque<String> moduleQueue;
    private java.util.List<String> failedModules;

    // ADFA-4900: wizard maps per-layer config (only set when the queue is {"maps"} from the wizard).
    private boolean hasMapsConfig;
    private String mapsVector, mapsSat, mapsTerrain;
    // ADFA-4898: last maps layer selection, retained process-scoped so a user-confirmed Retry of a
    // failed maps install re-fires with the same layers (same session; not persisted to disk).
    private static String sRetryMapsVector, sRetryMapsSat, sRetryMapsTerrain;
    private static boolean sRetryMapsSearch;
    private boolean mapsSearchOn;
    // K2GO-394, K2GO-593: the module download through dash-node (maps base maps, the Forgejo binary).
    // Held so the UI's Pause/Resume/Cancel reach it; null when nothing downloads.
    private volatile ModuleDownload moduleDownload;
    // K2GO-593: the Forgejo version that dash-node downloaded, which the forgejo runrole pins. "" when
    // the download did not give one (the role then downloads by itself); null before the download.
    private volatile String forgejoPinVersion;

    private File iiabRootDir;     // filesDir/rootfs
    private File debianRootfs;    // filesDir/rootfs/installed-rootfs/iiab

    @Override
    public void onCreate() {
        super.onCreate();
        InstallNotifications.createChannel(this);
        // ADFA-4895: listen for a returning validated network for as long as this service lives — i.e.
        // for the duration of the operation it owns. The observer is inert unless a rootfs download is
        // SOFTFAILED, so it costs nothing on module / reset / rebuild runs.
        NetworkStateLiveData.get(this).observeForever(networkResumeObserver);
    }

    /**
     * ADFA-4895: a default-network change arrived. Resume only when the transfer stopped on its own
     * and can still continue (SOFTFAILED), and only onto a network that actually reaches the internet
     * (VALIDATED) — a captive-portal association fires onAvailable too, and re-driving onto it would
     * just soft-fail again. PAUSED is deliberately left alone: the user stopped it, and a radio event
     * is not their decision to continue.
     *
     * <p>Covers both held cases with one guard: the 60 s unattended window (this fires and doResume()
     * cancels the pending expiry) and the indefinite user-present hold (fires with no window to
     * cancel). doResume() owns the single re-drive path — fresh attempt budget, locks re-taken, aria2
     * continues from its {@code .aria2} control file — and its own {@code isHeld()} guard debounces a
     * second token that lands before the state leaves SOFTFAILED.
     */
    private void onValidatedNetworkReturned() {
        if (finished || cancelled) return;
        // K2GO-593: a module download holds on mobile data with no consent and continues on Wi-Fi.
        ModuleDownload md = moduleDownload;
        if (md != null) md.evaluate();
        // K2GO-394: the maps base-map download is NOT driven from here -- dash-node owns its transport
        // resilience (its "basemaps" job re-runs aria2 with --continue and reports "Reconnecting n/5"),
        // the same self-healing path as ZIMs. The app just polls it. The manual Pause/Resume button
        // still drives it (a user decision, not a radio event); the rootfs-download resume below is
        // unrelated to maps.
        if (!InstallProgressRepository.get().current().isSoftFailed()) return;
        if (!org.appdevforall.k2go.networkpolicy.data.AndroidNetworkClassifier.hasValidatedInternet(this)) return;
        Log.i(TAG, "ADFA-4895: a validated network returned while the download was held — resuming");
        log("[Download] validated network returned — resuming the held download");
        doResume();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_CANCEL.equals(action)) {
            doCancel();
            return START_NOT_STICKY;
        }
        // ADFA-5119: pause and resume are not starts. They arrive while a pipeline is already
        // running, so they must not fall through to the `started` guard below — and they must not
        // stop the service: it stays in the foreground precisely so the notification survives a
        // pause and resume remains reachable from it.
        if (ACTION_PAUSE.equals(action)) {
            doPause();
            return START_NOT_STICKY;
        }
        if (ACTION_RESUME.equals(action)) {
            doResume();
            return START_NOT_STICKY;
        }
        if (ACTION_USER_ABSENT.equals(action)) {
            // ADFA-5119 (review): presence expires with the screen. A single touch used to disarm the
            // window for good, so touching it once and walking away left the service in the
            // foreground holding the marker with no timer and no transition — the same dead end the
            // window exists to close, reached by being briefly attentive.
            if (InstallProgressRepository.get().current().isSoftFailed() && heldExpiry == null) {
                Log.i(TAG, "the user left the screen — the held window starts again");
                beginHeldWindow();
            }
            return START_NOT_STICKY;
        }
        if (ACTION_USER_PRESENT.equals(action)) {
            // ADFA-5119: the window only exists to protect an install nobody is watching. Somebody is
            // watching, so it goes, and the held state now lasts as long as they need — taking the
            // choice away mid-thought would be worse than the stall it was guarding against.
            if (heldExpiry != null) {
                Log.i(TAG, "held window dropped: the user is on the screen");
                cancelHeldWindow();
            }
            return START_NOT_STICKY;
        }
        if (ACTION_REBUILD_DASHBOARD.equals(action)) {
            if (started) return START_NOT_STICKY;
            started = true;
            rebuildMode = true;
            org.appdevforall.k2go.InstallGuard.begin(this);   // exclusive: no concurrent proot op
            iiabRootDir = SystemStateEvaluator.rootfsBaseDir(this);
            debianRootfs = SystemStateEvaluator.rootfsDir(this);
            if (prootEngine == null) prootEngine = new PRootEngine();
            startForeground(InstallNotifications.ONGOING_ID, buildNotification(getString(R.string.k2go_dash_rebuilding)));
            acquireHardwareLocks();
            // ADFA-5011: tag posts as REBUILD so SetupProgressActivity treats this as a blocking rebuild
            // session (stays on the animation, no premature "nothing to do → redirect").
            InstallProgressRepository.get().beginRebuild();
            InstallProgressRepository.get().postProvisioning(getString(R.string.k2go_dash_rebuilding));
            new Thread(this::runDashboardRebuild, "dash-rebuild-service").start();
            return START_NOT_STICKY;
        }
        boolean isModules = ACTION_START_MODULES.equals(action);
        if (!ACTION_START.equals(action) && !isModules) {
            return START_NOT_STICKY;
        }
        if (started) {
            // Ignore a duplicate start (e.g. a double tap); an operation is already running.
            return START_NOT_STICKY;
        }
        started = true;
        moduleMode = isModules;
        // ADFA-5119: a module queue runs over a system that exists and keeps running, so abandoning
        // it must not touch the tier, the wishlists or setup_complete.
        if (isModules) work = org.appdevforall.k2go.install.domain.AbandonedInstall.Work.MODULE_QUEUE;
        // ADFA-4811: durable marker so the app stands back (no auto-start, keep the boot gate,
        // isSystemInstalled=false, no global proot kill) until this install reaches a clean terminal.
        org.appdevforall.k2go.InstallGuard.begin(this);

        iiabRootDir = SystemStateEvaluator.rootfsBaseDir(this);
        debianRootfs = SystemStateEvaluator.rootfsDir(this);

        if (isModules) {
            // ADFA-4476 slice 3: the service owns the module install queue, so it survives a
            // recreation (theme toggle / rotation) and can never launch two concurrent runroles.
            String[] mods = intent.getStringArrayExtra(EXTRA_MODULES);
            moduleQueue = new java.util.ArrayDeque<>();
            forgejoPinVersion = null;   // K2GO-593: each batch downloads (or finds) the binary again
            if (mods != null) {
                for (String m : mods) if (m != null && !m.isEmpty()) moduleQueue.add(m);
            }
            failedModules = new java.util.ArrayList<>();

            // ADFA-4900: pick up the wizard maps per-layer selection, if any.
            mapsVector = intent.getStringExtra(EXTRA_MAPS_VECTOR);
            mapsSat = intent.getStringExtra(EXTRA_MAPS_SAT);
            mapsTerrain = intent.getStringExtra(EXTRA_MAPS_TERRAIN);
            mapsSearchOn = intent.getBooleanExtra(EXTRA_MAPS_SEARCH, false);
            hasMapsConfig = mapsVector != null && moduleQueue.contains("maps");
            if (hasMapsConfig) {   // ADFA-4898: retain for a possible user-confirmed Retry of maps
                sRetryMapsVector = mapsVector; sRetryMapsSat = mapsSat;
                sRetryMapsTerrain = mapsTerrain; sRetryMapsSearch = mapsSearchOn;
            }

            startForeground(InstallNotifications.ONGOING_ID, buildNotification(getString(R.string.install_busy_modules)));
            // ADFA-4898: a new batch supersedes any earlier "Couldn't install" notification. Clearing it
            // at batch start covers both the retry case (no stale + live notification side by side) and
            // the success case (the old failure notification is gone before this batch's foreground one is
            // removed by teardown). The failure notification only ever auto-cancelled on tap before.
            InstallNotifications.cancelModuleFailure(this);
            acquireHardwareLocks();
            persistQueue();
            // Mark "running" immediately (currentModule null until the first dequeue) so the UI
            // locks and a resume cannot start a second loop.
            ModuleQueueRepository.get().postStarted(new java.util.ArrayList<>(moduleQueue), moduleQueue.size());
            new Thread(this::runModuleQueue, "module-queue-service").start();
            return START_NOT_STICKY;
        }

        // Snapshot start parameters (rootfs install).
        String tierName = intent.getStringExtra(EXTRA_TIER);
        tier = parseTier(tierName);
        arch = intent.getStringExtra(EXTRA_ARCH);
        if (arch == null) arch = "arm64-v8a";
        reinstall = intent.getBooleanExtra(EXTRA_REINSTALL, false);
        // K2GO-670: a damaged system is no system. A refusal before the wipe must then keep the marker
        // and offer recovery, not say that the library works as before.
        if (intent.getBooleanExtra(EXTRA_OVER_DAMAGED, false)) {
            work = org.appdevforall.k2go.install.domain.AbandonedInstall.Work.ROOTFS_BUILD;
        }
        resetMode = MODE_RESET.equals(intent.getStringExtra(EXTRA_MODE));

        startForeground(InstallNotifications.ONGOING_ID, buildNotification(getString(R.string.install_busy_provisioning)));
        acquireHardwareLocks();
        invalidateModuleStateTrust();

        if (resetMode) {
            // Scratch reset (ADFA-4476): wipe -> download Debian base -> extract -> bootstrap.
            // ADFA-5119: the reset route owns what happens after its own cancel; see the RESET note
            // in AbandonedInstall for why this one is deliberately left out of the new cleanup.
            work = org.appdevforall.k2go.install.domain.AbandonedInstall.Work.RESET;
            InstallProgressRepository.get().beginReset();
            // Mark "running" immediately so the UI locks before the wipe starts.
            InstallProgressRepository.get().postProvisioning(getString(R.string.install_status_wiping_old));
            new Thread(this::runResetPipeline, "reset-service").start();
        } else {
            InstallProgressRepository.get().beginInstall();
            // Mark "running" immediately so the UI locks and the button shows progress
            // even before aria2 reports the first tick.
            InstallProgressRepository.get().postDownloading(0, "");
            // Run the (blocking) wipe + download kickoff off the main thread.
            new Thread(this::runPipeline, "install-service").start();
        }
        return START_NOT_STICKY;
    }

    // ---------------------------------------------------------------- pipeline

    /** Record the tier being installed so a later content-only "Get more" can size correctly. */
    private void persistInstalledTier() {
        try {
            InstallStateStore.writeInstalledTier(this, tier.name());
        } catch (Exception ignore) { /* best-effort */ }
    }

    private void runPipeline() {
        try {
            // Non-destructive guard (ADFA-4725): an already-installed system is NEVER
            // re-extracted unless an explicit reinstall was requested, so the OS blocks and any
            // customized content are left untouched. Content ("Get more") is added by the wizard
            // through its own live channel, not here (ADFA-5192 retired the legacy companion leg).
            if (!reinstall && debianRootfs.exists() && debianRootfs.isDirectory()) {
                finishSuccess();
                return;
            }
            // ADFA-5119 (review): a fresh install — nothing on disk — is already building the system
            // that does not exist, and that is true BEFORE the preflight below, not after. The
            // storage refusal is the likeliest hard failure of all, and with `work` left at CONTENT
            // it cleared the install marker and lifted the gate onto an empty library: the very case
            // this ticket closes, reached by the commonest route.
            //
            // A reinstall is deliberately NOT narrowed here. Its old rootfs is still intact and still
            // bootable until wipeAndInstall() runs, so a refusal on that path must stay recoverable
            // by simply opening the app again. It is narrowed there instead, after the wipe.
            if (!debianRootfs.exists() || !debianRootfs.isDirectory()) {
                work = org.appdevforall.k2go.install.domain.AbandonedInstall.Work.ROOTFS_BUILD;
            }
            // ADFA-5105: from here on the pipeline extracts a rootfs (and, on reinstall, wipes the
            // existing one first). Refuse before any destructive step when it plainly won't fit —
            // UNKNOWN free space refuses too (a wipe that then runs out of disk leaves no bootable OS).
            if (!ensureSpaceForRootfs(reinstall)) return;
            if (reinstall && debianRootfs.exists() && debianRootfs.isDirectory()) {
                // K2GO-670: no wipe for a source that cannot give a new system.
                if (!ensureRootfsSource()) return;
                // ADFA-5023: a reinstall wipes the LIVE rootfs. Doing rm -rf while the server proot is up
                // is the corruption the legacy reset/delete guarded against (they refused when alive). If a
                // server is running, quiesce it (pdsm stop) FIRST, then wipe + download; the stop is async
                // so we continue in wipeAndInstall() from its callback. Server down (recovery path) → wipe now.
                if (org.appdevforall.k2go.ServerStateRepository.get().current().alive) {
                    postProvisioning(getString(R.string.server_shutting_down));
                    if (prootEngine == null) prootEngine = new PRootEngine();
                    prootEngine.executeInContainer(this, debianRootfs.getAbsolutePath(),
                            "/usr/bin/env PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin bash -lc '/usr/local/bin/pdsm stop'",
                            new PRootEngine.OutputListener() {
                                @Override public void onOutputLine(String line) { log("[Reinstall] pdsm stop: " + line); }
                                @Override public void onProcessExit(int exitCode) { wipeAndInstall(); }
                                @Override public void onError(String error) { log("[Reinstall] pdsm stop error (continuing): " + error); wipeAndInstall(); }
                            });
                    return;   // continues in wipeAndInstall()
                }
                wipeAndInstall();
                return;
            }
            // Fresh install (no rootfs present) — nothing to wipe or stop.
            if (cancelled) return;
            persistInstalledTier();
            startRootfsDownload();
        } catch (Exception e) {
            Log.e(TAG, "Install pipeline crashed", e);
            org.appdevforall.k2go.analytics.AnalyticsClient.with(this).logInstallFailed("download", "exception");
            fail(getString(R.string.install_error_download, String.valueOf(e.getMessage())));
        }
    }

    /** ADFA-5023: wipe the existing rootfs then start the fresh download. Split out so a reinstall over a
     *  live system can run this AFTER the async pdsm stop completes (server proot no longer writing). */
    private void wipeAndInstall() {
        if (cancelled) return;
        // ADFA-5070: the system about to be destroyed is what the content sessions
        // describe. Only the sessions — the orders are kept on this route, because
        // the wizard cleared them on entry and the user has just refilled them for
        // the system this is about to create.
        org.appdevforall.k2go.system.data.ContentStateInvalidator.replacementStarting(this,
                org.appdevforall.k2go.system.domain.SystemReplacement.Cause.REINSTALL);
        postProvisioning(getString(R.string.install_status_wiping_old));
        org.appdevforall.k2go.install.data.RootfsWipe.wipe(debianRootfs, "reinstall");
        if (cancelled) return;
        persistInstalledTier();
        startRootfsDownload();
    }

    /** False, with the reason through fail(), when the rootfs source is not usable. The system stays. */
    private boolean ensureRootfsSource() {
        if (aria2Manager == null) aria2Manager = new Aria2Manager();
        boolean usable = aria2Manager.sourceIsUsable(this, rootfsUrl(), rootfsTarget());
        if (cancelled) return false;
        log("[Install] source check: ok=" + usable);
        if (!usable) fail(getString(R.string.install_error_source));
        return usable;
    }

    private org.appdevforall.k2go.rootfs.domain.RootfsTier rootfsTier() {
        return (tier == null) ? org.appdevforall.k2go.rootfs.domain.RootfsTier.BASIC
                : org.appdevforall.k2go.rootfs.domain.RootfsTier.valueOf(tier.name());
    }

    private org.appdevforall.k2go.rootfs.domain.RootfsAbi rootfsAbi() {
        return (arch.contains("arm") && !arch.contains("64"))
                ? org.appdevforall.k2go.rootfs.domain.RootfsAbi.ARMEABI_V7A
                : org.appdevforall.k2go.rootfs.domain.RootfsAbi.ARM64_V8A;
    }

    private org.appdevforall.k2go.download.domain.RootfsManifest.Target rootfsTarget() {
        return new org.appdevforall.k2go.download.domain.RootfsManifest.Target(
                rootfsTier().id(), rootfsAbi().id());
    }

    // Unify the rootfs pointer URL through RootfsCatalog (single builder). The Context-aware
    // catalog routes to the dev_latest_* staging channel when the enable-rootfs-dev marker is set
    // in filesDir (K2GO-511), else the stable latest_*.
    private String rootfsUrl() {
        return new org.appdevforall.k2go.rootfs.data.RootfsCatalog(this).metaUrl(rootfsTier(), rootfsAbi());
    }

    private void startRootfsDownload() {
        // ADFA-5119: the one place where "there is no usable system" becomes certain. Both callers
        // reach here only after that is true — a fresh install found no rootfs, and a reinstall has
        // already wiped the old one — so this is where Cancel earns the right to be destructive.
        // Setting it earlier would catch a reinstall during its pdsm stop, while the old system is
        // still intact and still bootable.
        work = org.appdevforall.k2go.install.domain.AbandonedInstall.Work.ROOTFS_BUILD;
        if (aria2Manager == null) aria2Manager = new Aria2Manager();
        aria2Manager.startDownload(this, rootfsUrl(),
                rootfsTarget(),   // K2GO-554: rootfs opts into signature trust for this tier/ABI
                new Aria2Manager.DownloadListener() {
            @Override
            public void onProgress(int percentage, String speed, String eta) {
                // Still live, and not a leftover: Aria2NetworkProfiler reports through this form
                // ("Test IPv4", "Test IPv6", then the winner) before the real transfer begins, so
                // an empty override here would blank the status line for the whole probe. It has
                // no rate and no estimate to carry — those only exist once aria2 is transferring.
                if (cancelled) return;
                // ADFA-5119: the attempt counter travels with every tick of a retried download.
                // This override is the profiler's path — "Test IPv4", "Test IPv6" — and the profiler
                // runs again at the start of each attempt, so without carrying the note here the
                // count is wiped exactly when the user needs it: while the same three probes scroll
                // past for the third time with nothing to say which time it is.
                InstallProgressRepository.get().postDownloading(percentage, speed, "", attemptNote());
                updateNotification(getString(R.string.install_status_os_download, percentage, speed));
            }

            @Override
            public void onProgress(int percentage, String speed, String eta,
                                   long bytesPerSecond, long etaSeconds, long completedBytes) {
                if (cancelled) return;
                // ADFA-4895: no smoothing here, deliberately, and it is not an oversight — a first
                // pass used EtaSmoother and the label froze at "about 26 min" for half a download
                // that took sixty seconds. Two reasons, and the second is the one that matters:
                // the smoother adopts its first reading immediately, which lands while aria2 is
                // still ramping and is the worst estimate of the whole run; and its dwell only
                // advances while the value holds steady, so a figure that moves every tick resets
                // the window forever and nothing ever replaces that first reading.
                //
                // The deeper reason is that this signal does not need it. Extraction wobbles
                // because files decompress at wildly different speeds; a transfer rate over a
                // network is comparatively steady — 34 to 40 MiB/s across a whole run, measured.
                // Fed a steady rate the estimate moves smoothly on its own, and moving is what an
                // estimate is supposed to do.
                // ADFA-5119: bytes are moving again, so the attempt budget is spent and refilled. A
                // transfer that hiccups once an hour over a long download must not arrive at the
                // third hiccup and hand the user a decision about a link that is working.
                // ADFA-5119 (review): the budget refills on real ADVANCE, not on a rate being
                // printed. Resetting on any nonzero tick meant a flapping link — a few bytes, a
                // stall, a few bytes — went back to "1 of 3" forever and never handed the decision
                // over. Comparing against where the last attempt stopped is what makes the loop
                // terminate, and it is what a global ceiling would have papered over with a number
                // nobody could justify.
                // Bytes, not percent. A first pass compared whole percentage points, and on a 1.9 GiB
                // rootfs one point is nineteen megabytes — so a link that pushed five through and
                // died would have kept escalating with real progress behind it, which is the exact
                // case a flapping connection produces. A megabyte is the bar: enough that a flicker
                // does not count, small enough that anything a bad link genuinely delivers does.
                if (DownloadRetryPolicy.progressForgivesAttempts(completedBytes, attemptFloorBytes)) {
                    attemptFloorBytes = completedBytes;
                    softAttempts = 0;
                }
                int bucket = org.appdevforall.k2go.install.domain.EtaSmoother.bucketOf(etaSeconds);
                InstallProgressRepository.get().postDownloading(percentage, speed, formatEta(bucket),
                        attemptNote());
                updateNotification(getString(R.string.install_status_os_download, percentage, speed));
            }

            /**
             * ADFA-5119: a pause is not a cancellation and must not tear anything down. The partial
             * file and its control file stay on disk, the guard stays held, and the service stays in
             * the foreground so the notification can offer Resume.
             */
            @Override
            public void onPaused() {
                if (cancelled) return;
                InstallProgressRepository.get().postPaused(
                        InstallProgressRepository.get().current().percent);
                // Nothing is transferring, and a pause can last hours. Holding a wake lock and a
                // high-performance Wi-Fi lock through it would drain the battery for no transfer at
                // all; doResume() takes them again.
                releaseHardwareLocks();
                // The percentage stays, the rate goes — nothing is moving, so there is no rate to
                // report. Composed rather than a new format string: one less thing to translate for a
                // file that is not supposed to survive this PR.
                updateNotification(getString(R.string.k2go_dl_paused_notif) + "  ·  "
                        + InstallProgressRepository.get().current().percent + "%");
            }

            @Override
            public void onComplete(String downloadPath) {
                onComplete(downloadPath, 0L);   // K2GO-554: a caller that does not report trust means untrusted
            }

            @Override
            public void onComplete(String downloadPath, long trustedTotal) {
                if (cancelled) return;
                onRootfsDownloaded(downloadPath, trustedTotal);
            }

            @Override
            public void onError(String error) {
                org.appdevforall.k2go.analytics.AnalyticsClient.with(InstallService.this).logInstallFailed("download", "network");
                fail(getString(R.string.install_error_download, error));
            }

            /**
             * ADFA-5119: a dropped transfer is not the end of the install.
             *
             * <p>This is the transition the state model was missing. DOWNLOADING went straight to
             * FAILED, FAILED is terminal, the gate lifts on a terminal — so by the time anything
             * could have offered a retry the user was already looking at a library with no system.
             * The fix is not a button, it is not going terminal in the first place.
             *
             * <p>Only the kinds where the bytes on disk are still worth something come here, which
             * is what makes Retry honest: it continues from the control file rather than starting
             * over. UNKNOWN is included on purpose — aria2's own code 1 covers transient conditions
             * as often as real ones, and the two mistakes are not equal. Offering a retry that fails
             * again costs one tap; treating a recoverable stop as permanent costs the whole download.
             */
            @Override
            public void onError(String error,
                                org.appdevforall.k2go.download.domain.Aria2Exit.Kind kind) {
                if (cancelled || finished) return;
                lastStopKind = kind;
                if (!DownloadRetryPolicy.isRetryable(kind)) {
                    onError(error);
                    return;
                }
                org.appdevforall.k2go.analytics.AnalyticsClient.with(InstallService.this)
                        .logInstallFailed("download", "soft_" + kind.name().toLowerCase(Locale.US));
                softFail(kind, error);
            }

            @Override
            public void onIntegrityFailure(String reason) {
                // ADFA-4676: the download completed but failed the app-side integrity
                // gate (size/SHA-256). Surface it as a verification failure, not a
                // generic network error.
                Log.e(TAG, "Rootfs download failed integrity verification: " + reason);
                org.appdevforall.k2go.analytics.AnalyticsClient.with(InstallService.this).logInstallFailed("download", "verify");
                fail(getString(R.string.install_error_verify));
            }
        });
    }

    /** @param trustedTotal the signed uncompressed size of a trusted download, or 0 (full slow path). */
    private void onRootfsDownloaded(String downloadPath, long trustedTotal) {
        // K2GO-554 D6: a trusted (officially signed) download skips the listing pass; the extract bar is
        // then driven by feeder bytes against the signed uncompressed size (K2GO-569: usize).
        final boolean singlePass = trustedTotal > 0L;
        // ADFA-5118: the archive-listing pass is now the determinate VERIFY phase of the unified bar.
        // Start indeterminate (-1) until the first byte lands; the gzip feeder then drives real % + ETA.
        InstallProgressRepository.get().postVerifying(-1, "", "");
        updateNotification(getString(R.string.install_status_extracting));

        File downloadDir = new File(downloadPath);
        File[] archives = downloadDir.listFiles((dir, name) -> name.endsWith(".tar.xz") || name.endsWith(".tar.gz"));
        if (archives == null || archives.length == 0) {
            org.appdevforall.k2go.analytics.AnalyticsClient.with(this).logInstallFailed("download", "no_archive");
            fail(getString(R.string.install_error_no_archive));
            return;
        }

        File downloadedArchive = archives[0];
        // ADFA-5119 (review): keep the handle. Created inline and dropped, a cancellation had no way
        // to stop tar, so the cleanup's rm -rf raced a process still writing the tree.
        extractor = new TarExtractor();
        extractor.startExtraction(this, downloadedArchive.getAbsolutePath(), iiabRootDir.getAbsolutePath(),
                trustedTotal,
                new TarExtractor.ExtractionListener() {
                    // ADFA-5118: once byte-based progress arrives (gzip path), it owns the unified bar;
                    // the member-count callback is only the fallback for a non-gzip archive.
                    private volatile boolean byteSeen = false;
                    // ADFA-5118: the ETA is shown only during EXTRACT. A countdown during VERIFY would
                    // have to guess the (slower, write-bound) extract time and then jump upward at the
                    // handoff, so verify shows bar + % + file only. The smoother debounces the single
                    // extract countdown so its text doesn't flicker at a boundary.
                    private final org.appdevforall.k2go.install.domain.EtaSmoother etaSmoother =
                            new org.appdevforall.k2go.install.domain.EtaSmoother(5000L);

                    @Override
                    public void onExtractPhase(TarExtractor.Phase phase, int passPercent, long etaSeconds, String line) {
                        byteSeen = true;
                        boolean extract = phase == TarExtractor.Phase.EXTRACT;
                        // K2GO-554 D6: the trusted path runs a single extract pass (no verify listing), so it
                        // owns the whole bar; the untrusted path keeps verify=[0,50) + extract=[50,100).
                        int unified = singlePass
                                ? org.appdevforall.k2go.deploy.domain.ExtractProgress.unifiedPercent(passPercent, 0, 1)
                                : org.appdevforall.k2go.deploy.domain.ExtractProgress.unifiedPercent(passPercent, extract);
                        if (extract) {
                            int bucket = etaSmoother.smooth(
                                    org.appdevforall.k2go.install.domain.EtaSmoother.bucketOf(etaSeconds),
                                    android.os.SystemClock.elapsedRealtime());
                            InstallProgressRepository.get().postExtracting(unified, line, formatEta(bucket));
                        } else {
                            InstallProgressRepository.get().postVerifying(unified, line, "");   // no countdown during verify
                        }
                    }

                    @Override
                    public void onProgress(int percent, long done, long total, String line) {
                        if (byteSeen) return;   // gzip path drives the unified bar; ignore member % there
                        InstallProgressRepository.get().postExtracting(percent, line);   // non-gzip fallback
                    }

                    @Override
                    public void onComplete(String destDir) {
                        if (cancelled) return;
                        downloadedArchive.delete();
                        File prootTmp = new File(getCacheDir(), "proot_tmp");
                        if (!prootTmp.exists()) prootTmp.mkdirs();
                        File binDir = new File(getFilesDir(), "usr/bin");
                        if (binDir.exists()) {
                            try {
                                ProcessRunner.Result chmod = ProcessRunner.run(new String[]{"chmod", "-R", "755", binDir.getAbsolutePath()});
                                if (!chmod.isSuccess()) {
                                    Log.w(TAG, "chmod on usr/bin failed (exit " + chmod.exitCode + "): " + chmod.output);
                                }
                            } catch (Exception e) {
                                Log.w(TAG, "chmod on usr/bin failed", e);
                            }
                        }

                        finishSuccess();
                    }

                    @Override
                    public void onError(String error) {
                        // ADFA-5105: don't leave the compressed .tar.gz behind on a failed extract —
                        // on success it's deleted below, but a failure used to keep it, silently
                        // holding ~2–3 GB until the next attempt.
                        downloadedArchive.delete();
                        org.appdevforall.k2go.analytics.AnalyticsClient.with(InstallService.this).logInstallFailed("extract", "extract_error");
                        fail(getString(R.string.install_error_extraction, error));
                    }
                });
    }

    // ------------------------------------------------------------ reset pipeline

    /**
     * Scratch reset (ADFA-4476): wipe the installed rootfs, download the Debian
     * base tarball, extract it and bootstrap IIAB. Same steps as the former
     * inline flow in ResetDeleteController, now owned by the service so it
     * survives a configuration-change recreation. Progress is tagged RESET.
     */
    private void runResetPipeline() {
        try {
            // ADFA-5105: reset wipes the rootfs and re-extracts a base one. Refuse before the wipe
            // when it won't fit (fail-safe on UNKNOWN free space too).
            if (!ensureSpaceForRootfs(true)) return;
            // ADFA-5070: stop and forget the downloads before the rootfs they were
            // writing into goes away.
            org.appdevforall.k2go.system.data.ContentStateInvalidator.replacementStarting(this,
                    org.appdevforall.k2go.system.domain.SystemReplacement.Cause.RESET);
            // 1. WIPE
            postProvisioning(getString(R.string.install_status_wiping_old));
            org.appdevforall.k2go.install.data.RootfsWipe.wipe(debianRootfs, "reset");
            // The system is gone from here on, and no wizard ran before a reset,
            // so any order still pending was placed against what was just wiped.
            org.appdevforall.k2go.system.data.ContentStateInvalidator.replacementSucceeded(this,
                    org.appdevforall.k2go.system.domain.SystemReplacement.Cause.RESET);
            debianRootfs.mkdirs();
            if (cancelled) return;

            // 2. DOWNLOAD
            InstallProgressRepository.get().postDownloading(0, "");
            updateNotification(getString(R.string.install_status_downloading_debian));

            String archSuffix = (arch.contains("arm") && !arch.contains("64")) ? "arm" : "aarch64";
            final String tarball = "debian-trixie-" + archSuffix + "-pd-v4.29.0.tar.xz";
            String url = org.appdevforall.k2go.config.DownloadEndpoints.prootDistroBase() + tarball;

            if (aria2Manager == null) aria2Manager = new Aria2Manager();
            aria2Manager.startDownload(this, url, new Aria2Manager.DownloadListener() {
                @Override
                public void onProgress(int percentage, String speed, String eta) {
                    if (cancelled) return;
                    InstallProgressRepository.get().postDownloading(percentage, speed);
                    updateNotification(getString(R.string.install_status_debian_download, percentage, speed));
                }

                @Override
                public void onComplete(String downloadPath) {
                    if (cancelled) return;
                    resetExtractAndBootstrap(downloadPath, tarball);
                }

                @Override
                public void onError(String error) {
                    fail(getString(R.string.install_error_download, error));
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "Reset pipeline crashed", e);
            fail(getString(R.string.install_error_reset, String.valueOf(e.getMessage())));
        }
    }

    /** Extract the downloaded Debian tarball (xz | tar) and bootstrap IIAB. */
    private void resetExtractAndBootstrap(String downloadPath, String tarball) {
        try {
            // 3. EXTRACT
            InstallProgressRepository.get().postExtracting(getString(R.string.install_status_extracting_base));
            updateNotification(getString(R.string.install_status_extracting_base));

            File downloadedArchive = new File(downloadPath, tarball);
            File staticTar = new File(getApplicationInfo().nativeLibraryDir, "libtar.so");
            File staticXz = new File(getApplicationInfo().nativeLibraryDir, "libxz.so");
            String tarBin = staticTar.exists() ? staticTar.getAbsolutePath() : "tar";
            String xzBin = staticXz.exists() ? staticXz.getAbsolutePath() : "xz";

            // Pipe xz directly into tar to bypass Android's limited PATH.
            // D2 follow-up (ADFA-4718): single-quote the interpolated binary/paths so the pipe
            // is robust even if a path ever contained spaces/metacharacters (app-internal today),
            // matching the backup pipe (D11). The literal --exclude keeps its own quoting.
            String extractCmd = "'" + xzBin + "' -d -c '" + downloadedArchive.getAbsolutePath() + "' | '" + tarBin
                    + "' --exclude='*/dev/*' --strip-components=1 -xf - -C '" + debianRootfs.getAbsolutePath() + "'";

            Process pExt = Runtime.getRuntime().exec(new String[]{"/system/bin/sh", "-c", extractCmd});
            BufferedReader errReader = new BufferedReader(new InputStreamReader(pExt.getErrorStream()));
            StringBuilder errMsg = new StringBuilder();
            String errLine;
            while ((errLine = errReader.readLine()) != null) {
                errMsg.append(errLine).append("\n");
                Log.e(TAG, "[TAR Extractor] " + errLine);
            }
            int exitCode = pExt.waitFor();
            if (exitCode != 0) {
                throw new Exception("Extraction failed (Code " + exitCode + "):\n" + errMsg.toString());
            }
            downloadedArchive.delete();
            if (cancelled) return;

            // 4. BOOTSTRAP IIAB
            postProvisioning(getString(R.string.install_status_bootstrapping));

            // DNS is written at the chokepoint (PRootEngine) before the bootstrap run.
            if (prootEngine == null) prootEngine = new PRootEngine();
            String bootstrapCmd = "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin && "
                    + "export DEBIAN_FRONTEND=noninteractive && "
                    + "apt-get update && apt-get install -y curl ca-certificates nano sudo && "
                    + "curl -fsSL https://raw.githubusercontent.com/appdevforall/KnowledgeToGo/main/iiab-android -o /usr/local/sbin/iiab-android && "
                    + "chmod +x /usr/local/sbin/iiab-android && "
                    + "apt-get clean && apt-get autoremove -y && rm -rf /var/lib/apt/lists/* /tmp/* /root/.cache";

            prootEngine.executeInContainer(this, debianRootfs.getAbsolutePath(), "/bin/bash -c '" + bootstrapCmd + "'",
                    new PRootEngine.OutputListener() {
                        @Override public void onOutputLine(String line) { log("[Bootstrap] " + line); }
                        @Override public void onProcessExit(int exitCode2) { finishSuccess(); }
                        @Override public void onError(String error) { fail(getString(R.string.install_error_bootstrap, error)); }
                    });
        } catch (Exception e) {
            fail(getString(R.string.install_error_extract_bootstrap, e.getMessage()));
        }
    }

    // ------------------------------------------------------------ module queue

    private void runModuleQueue() {
        // ADFA-4842: a real module runrole (kolibri/calibreweb/…) modifies system packages/config and
        // restarts services, so it must own the rootfs exclusively — stop the server's SERVICES first
        // (pdsm stop) so it never runs alongside a live server writing the same DBs/config (the
        // data-corruption risk). The install index restarts the server after the queue and only then
        // redirects to a live Library. Maps is the exception: it coexists with a live server (adds
        // tiles, doesn't touch the REST core), so a maps-only batch skips the stop entirely — no
        // needless server bounce for the wizard/Get-More maps flow.
        if (cancelled) return;
        boolean anyRealModule = false;
        for (String m : moduleQueue) if (!"maps".equals(m)) { anyRealModule = true; break; }
        if (!anyRealModule) { installNextModule(); return; }
        // K2GO-593: pdsm stop also stops dash-node, so its download must end before the stop.
        if (moduleQueue.contains(ForgejoBinaryPin.MODULE) && forgejoPinVersion == null) {
            String ownerPin = ForgejoBinaryPin.ownerPin(readLocalVars());
            if (ownerPin != null) {
                // The owner chose a version: the role downloads that one, as before.
                log("[forgejo] local_vars pins forgejo_version " + ownerPin + "; the role downloads the binary");
                forgejoPinVersion = "";
            } else {
                downloadForgejoBinaryThen(this::runModuleQueue);
                return;
            }
        }
        updateNotification(getString(R.string.server_shutting_down));
        log("[Modules] Stopping server services before runroles (exclusive rootfs)...");
        if (prootEngine == null) prootEngine = new PRootEngine();
        prootEngine.executeInContainer(this, debianRootfs.getAbsolutePath(),
                "/usr/bin/env PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin bash -lc '/usr/local/bin/pdsm stop'",
                new PRootEngine.OutputListener() {
                    @Override public void onOutputLine(String line) { log("[Modules] pdsm stop: " + line); }
                    @Override public void onProcessExit(int exitCode) { installNextModule(); }
                    @Override public void onError(String error) {
                        log("[Modules] pdsm stop error (continuing): " + error);
                        installNextModule();
                    }
                });
    }

    /**
     * Dequeue and install one module, then chain to the next from the proot callback.
     * Owned by the service, so a Fragment recreation cannot start a second loop and there
     * is never more than one runrole in flight (ADFA-4476 slice 3, superseding the
     * ADFA-4458/4519 Fragment-scoped re-entry guard).
     */
    private void installNextModule() {
        if (cancelled) return;
        if (moduleQueue.isEmpty()) {
            finishModuleQueue();
            return;
        }
        final String nextModule = moduleQueue.poll();
        persistQueue();

        // D2: nextModule is interpolated into a command run as root inside the container
        // (sed/echo/runrole). Only allow names from the known catalog with no shell
        // metacharacters; fail closed and skip anything else.
        if (!ModuleName.isAllowed(nextModule, ModuleRegistry.validYamlKeys())) {
            Log.e(TAG, "Refusing to install unrecognized/unsafe module name: " + nextModule);
            log("[Security] Skipped invalid module: " + nextModule);
            installNextModule();
            return;
        }

        ModuleQueueRepository.get().postRunning(nextModule, moduleQueue.size());
        updateNotification(getString(R.string.install_status_installing_module, nextModule));

        if (prootEngine == null) prootEngine = new PRootEngine();

        // Speculative local_vars edit BEFORE runrole (same command as the former Fragment loop):
        // reverted on failure so a failed module is not left looking installed/enabled.
        // ADFA-4629: the Ansible ROLE directory name can differ from the local_vars
        // variable base -- upstream's runrole documents this (role 'calibre-web' uses var
        // 'calibreweb'; also iiab-admin, osm-vector-maps). Keep writing <varBase>_install/
        // enabled, but hand runrole the ROLE name. RoleNames is a hardcoded, unit-tested
        // map, so the value is safe to interpolate; assert well-formed as a defensive D2 guard.
        final String roleName = org.appdevforall.k2go.deploy.domain.RoleNames.roleFor(nextModule);
        if (!org.appdevforall.k2go.deploy.domain.ModuleName.isWellFormed(roleName)) {
            Log.e(TAG, "Refusing runrole with a malformed role name: " + roleName);
            log("[Security] Skipped invalid role name: " + roleName);
            installNextModule();
            return;
        }

        // ADFA-5228: drive a determinate bar from the runrole's task stream. The table is the
        // module's ordered task names (assets/runrole/<role>.txt); with no table the progress stays
        // indeterminate and the row keeps its spinner. remaining/lastPct are captured for the
        // worker-thread output callback below.
        final java.util.List<String> tasks = RunroleTables.tasksFor(this, roleName);
        final org.appdevforall.k2go.install.domain.RunroleProgress progress =
                new org.appdevforall.k2go.install.domain.RunroleProgress(tasks);
        // ADFA-5228: learned per-task durations for the ETA + a fresh timer for this run.
        final java.util.Map<String, Long> learned = RunroleDurationStore.load(this, roleName);
        final org.appdevforall.k2go.install.domain.RunroleTimings timings =
                new org.appdevforall.k2go.install.domain.RunroleTimings();
        final long startMs = System.currentTimeMillis();
        final int remainingSnapshot = moduleQueue.size();
        final int[] lastPct = { Integer.MIN_VALUE };
        if (progress.hasTable()) postModuleStart(nextModule, remainingSnapshot, true);

        // ADFA-4900: for the wizard maps flow, write the full per-layer maps_* var set before
        // runrole (the generic <key>_install/_enabled echo can't express quality/off/search).
        final String plainCmd = ("maps".equals(nextModule) && hasMapsConfig)
                ? mapsInstallCmd()
                : "sed -i -E '/^[[:space:]]*" + nextModule + "_(install|enabled)[[:space:]]*:/d' /etc/iiab/local_vars.yml && " +
                "echo '" + nextModule + "_install: True' >> /etc/iiab/local_vars.yml && " +
                "echo '" + nextModule + "_enabled: True' >> /etc/iiab/local_vars.yml && " +
                "cd /opt/iiab/iiab && ./runrole " + roleName;
        // K2GO-593: pin the version that dash-node downloaded, for this run only, so the role uses that
        // file. pinCommand is null for a version that is not X.Y.Z: then the role downloads by itself.
        final String pin = ForgejoBinaryPin.MODULE.equals(nextModule)
                ? ForgejoBinaryPin.pinCommand(forgejoPinVersion) : null;
        final String runroleCmd = pin == null ? plainCmd
                : pin + " && " + plainCmd + " ; rc=$? ; " + ForgejoBinaryPin.UNPIN + " ; exit $rc";
        // K2GO-464: refresh the stale rootfs apt index before the runrole, or a pinned dep 404s as the
        // box ages. Best-effort (short timeout, || true) so an offline/local-only install still runs.
        // K2GO-593: a Cancel SIGKILLs the runrole, also during dpkg; finish any interrupted dpkg first.
        // K2GO-618: on a rootfs with the old calibre-web role, let the role's git pull run (Retry).
        final String preStep = org.appdevforall.k2go.install.domain.CalibreWebGitignore.preStep(nextModule);
        final String installCmd =
                "DEBIAN_FRONTEND=noninteractive dpkg --force-confdef --force-confold --configure -a < /dev/null || true ; "
                + "apt-get -o Acquire::http::Timeout=10 -o Acquire::https::Timeout=10 update || true ; "
                + (preStep == null ? "" : preStep + " ; ") + runroleCmd;

        // K2GO-394: the runrole (post-processing) as a deferred step. For maps it runs only AFTER the
        // base maps are downloaded through dash-node (the gate below); other modules run it at once.
        final Runnable startRunrole = () -> {
        // ADFA-4435: Ansible can print its failure to stdout yet still exit 0, so the verdict
        // considers the output as well as the exit code (pure, unit-tested domain object).
        final AnsibleRunOutcome outcome = new AnsibleRunOutcome();
        startModuleStallWatch(nextModule);   // ADFA-4898 P4: watch this runrole for a stall (surface only)
        prootEngine.executeInContainer(this, debianRootfs.getAbsolutePath(), installCmd, new PRootEngine.OutputListener() {
            @Override
            public void onOutputLine(String line) {
                lastModuleMovementMs = android.os.SystemClock.elapsedRealtime();   // ADFA-4898 P4: heartbeat
                outcome.observe(line);
                log("[Ansible] " + line);
                // ADFA-5228: advance the determinate bar as known tasks are reached. Post only on a
                // percent change so LiveData isn't spammed per output line.
                if (progress.hasTable()) {
                    progress.observe(line);
                    String tn = org.appdevforall.k2go.install.domain.RunroleProgress.taskName(line);
                    if (tn != null) timings.onTask(tn, System.currentTimeMillis());
                    int pct = progress.percent();
                    if (pct != lastPct[0]) {
                        lastPct[0] = pct;
                        long eta = estimateEtaSeconds(progress, tasks, learned, startMs);
                        ModuleQueueRepository.get().postRunning(nextModule, remainingSnapshot, pct, eta);
                    }
                }
            }

            @Override
            public void onProcessExit(int exitCode) {
                if (cancelled) return;
                // Phantom-process killer (Android 12+) can SIGKILL container children -> exit 137.
                if (exitCode == 137) log("[Install] " + nextModule + " killed by the system (exit 137)");
                if (outcome.failed(exitCode)) {
                    failedModules.add(nextModule);
                    log("[Install] FAILED: " + nextModule + " (exit=" + exitCode + ")");
                    org.appdevforall.k2go.analytics.AnalyticsClient.with(InstallService.this).logModuleInstall(nextModule, false);
                    revertModuleInLocalVars(nextModule, InstallService.this::installNextModule);
                } else {
                    // ADFA-5228: finish the determinate bar at exactly 100 before advancing (never
                    // above). The next installNextModule() supersedes it with the following module's
                    // state, so this only lingers on the just-finished module's own detail view.
                    if (progress.hasTable()) {
                        // ADFA-5228: close the timings and blend them into the per-role store so the
                        // next install's ETA is sharper; finish the bar at exactly 100.
                        timings.finish(System.currentTimeMillis());
                        RunroleDurationStore.blendAndSave(InstallService.this, roleName, timings.durationsMs());
                        ModuleQueueRepository.get().postRunning(nextModule, remainingSnapshot, 100, 0L);
                    }
                    org.appdevforall.k2go.analytics.AnalyticsClient.with(InstallService.this).logModuleInstall(nextModule, true);
                    installNextModule();
                }
            }

            @Override
            public void onError(String error) {
                if (cancelled) return;
                // The container could not run at all: report this module and stop the batch
                // (matches the former loop, which aborted on a proot error).
                failedModules.add(nextModule);
                log("[Install] ERROR: " + nextModule + " (" + error + ")");
                org.appdevforall.k2go.analytics.AnalyticsClient.with(InstallService.this).logModuleInstall(nextModule, false);
                moduleQueue.clear();
                revertModuleInLocalVars(nextModule, InstallService.this::finishModuleQueue);
            }
        });
        };
        // K2GO-394: for maps, download the base maps through dash-node first (server up, resilient),
        // then run the role -- which post-processes and skips the downloads via creates:. Other modules
        // run the role directly.
        if ("maps".equals(nextModule) && hasMapsConfig) {
            downloadMapsBasemapsThenRun(nextModule, startRunrole);
        } else {
            startRunrole.run();
        }
    }

    /**
     * ADFA-5228: seconds remaining for the current module — the learned durations of the remaining
     * tasks when all are known, otherwise the rate observed in this run. Pure delegation to
     * {@link org.appdevforall.k2go.install.domain.RunroleEta}; returns -1 when there's nothing to go on.
     */
    private static long estimateEtaSeconds(org.appdevforall.k2go.install.domain.RunroleProgress progress,
                                           java.util.List<String> tasks,
                                           java.util.Map<String, Long> learned, long startMs) {
        int total = progress.total();
        int reached = progress.reached();
        int remaining = total - reached;
        long knownRemainingSec = -1L;
        if (!learned.isEmpty() && remaining > 0 && tasks != null) {
            long sumMs = 0L;
            boolean allKnown = true;
            for (int i = reached; i < tasks.size(); i++) {
                Long d = learned.get(tasks.get(i));
                if (d == null) { allKnown = false; break; }
                sumMs += d;
            }
            if (allKnown) knownRemainingSec = Math.round(sumMs / 1000.0);
        }
        long elapsedSec = Math.max(0L, (System.currentTimeMillis() - startMs) / 1000L);
        return org.appdevforall.k2go.install.domain.RunroleEta.secondsRemaining(
                remaining, knownRemainingSec, reached, elapsedSec);
    }

    /**
     * ADFA-4435: roll back the speculative local_vars edit made before runrole, so a failed or
     * cancelled install is not left looking installed/enabled. Always runs {@code then} afterwards.
     *
     * <p>ADFA-4898 P5: write {@code <mod>_install: False} / {@code <mod>_enabled: False} explicitly
     * rather than only deleting the speculative lines. Both read as "not installed" (the reader keys on
     * the flag being true), but an explicit False also tells a later ansible run the module is off, so a
     * partially-installed module is never offered as installed. The leading sed-delete keeps it
     * idempotent, and the write-before-runrole path deletes these lines before echoing True on a retry.
     */
    private void revertModuleInLocalVars(String module, Runnable then) {
        if (prootEngine == null) prootEngine = new PRootEngine();
        String revertCmd = "sed -i -E '/^[[:space:]]*" + module + "_(install|enabled)[[:space:]]*:/d' /etc/iiab/local_vars.yml && " +
                "echo '" + module + "_install: False' >> /etc/iiab/local_vars.yml && " +
                "echo '" + module + "_enabled: False' >> /etc/iiab/local_vars.yml ; " +
                // K2GO-593: a killed runrole leaves its task dirs (a partial download) behind, and
                // the forgejo version pin of that run.
                "rm -rf /root/.ansible/tmp/ansible-tmp-* ; " + ForgejoBinaryPin.UNPIN;
        prootEngine.executeInContainer(this, debianRootfs.getAbsolutePath(), revertCmd, new PRootEngine.OutputListener() {
            @Override public void onOutputLine(String line) { }
            @Override public void onProcessExit(int exitCode) { then.run(); }
            @Override public void onError(String error) { then.run(); }
        });
    }

    // ---- ADFA-4898 P4 / K2GO-393 A4: movement-based stall watch (surface, then kill a forever-hang) --

    /**
     * Watch the running module for movement: a runrole output line (stamped in onOutputLine) OR growth
     * of the places where it writes ({@link org.appdevforall.k2go.install.domain.ModuleWritePlaces}).
     * No movement for {@link #MODULE_STALL_MS} surfaces a "stalled" hint; for the much longer
     * {@link #MODULE_HARD_STALL_MS} the install has hung, so {@link #hardStallKill} ends it. Re-armed
     * per module; the growth covers quiet phases that emit no log.
     */
    private void startModuleStallWatch(final String moduleKey) {
        stopModuleStallWatch();
        lastModuleMovementMs = android.os.SystemClock.elapsedRealtime();
        lastModuleDirSize = -1L;
        moduleStallKilled = false;
        final int gen = ++moduleStallGen;
        ModuleQueueRepository.get().postStalled(false);
        if (!org.appdevforall.k2go.install.domain.ModuleWritePlaces.knows(moduleKey)) {
            log("[Stall] no folder listed for '" + moduleKey + "' in ModuleWritePlaces; the watch sees only the shared tools");
        }
        moduleStallCheck = new Runnable() {
            @Override public void run() {
                if (finished || cancelled) return;
                org.appdevforall.k2go.util.AppExecutors.get().io().execute(() -> {
                    long size = moduleWriteDirSize(moduleKey);
                    if (size >= 0 && size != lastModuleDirSize) {
                        lastModuleDirSize = size;
                        lastModuleMovementMs = android.os.SystemClock.elapsedRealtime();
                    }
                    long now = android.os.SystemClock.elapsedRealtime();
                    boolean fresh = org.appdevforall.k2go.env.Freshness.fresh(
                            lastModuleMovementMs, now, MODULE_STALL_MS);
                    ModuleQueueRepository.get().postStalled(!fresh);
                    // K2GO-393 (A4): a much longer dead window is a real hang; kill on the main thread.
                    boolean hardStalled = !org.appdevforall.k2go.env.Freshness.fresh(
                            lastModuleMovementMs, now, MODULE_HARD_STALL_MS);
                    if (hardStalled) heldHandler.post(() -> hardStallKill(moduleKey, gen));
                });
                heldHandler.postDelayed(this, MODULE_STALL_POLL_MS);
            }
        };
        heldHandler.postDelayed(moduleStallCheck, MODULE_STALL_POLL_MS);
    }

    private void stopModuleStallWatch() {
        if (moduleStallCheck != null) { heldHandler.removeCallbacks(moduleStallCheck); moduleStallCheck = null; }
        ModuleQueueRepository.get().postStalled(false);
    }

    /**
     * K2GO-393 (A4): kill a runrole hung for {@link #MODULE_HARD_STALL_MS}. The kill ends the run, so
     * installNextModule's failure path (onError when the kill closes the output stream, else
     * onProcessExit) reverts the module and offers Retry -- no new plumbing. {@code cancelled} is left
     * unset so that callback runs (the cancel path suppresses it). {@code gen} drops a kill queued for
     * a module that has since ended.
     *
     * <p>K2GO-593: forceKill SIGKILLs proot, and PTRACE_O_EXITKILL (K2GO-544) makes the kernel kill
     * its box processes too, so no orphan keeps working after the kill.
     */
    private void hardStallKill(final String moduleKey, final int gen) {
        if (gen != moduleStallGen || finished || cancelled || moduleStallKilled) return;
        moduleStallKilled = true;
        log("[Stall] '" + moduleKey + "' made no progress for " + (MODULE_HARD_STALL_MS / 1000)
                + "s; killing the runrole so it fails through to Retry");
        stopModuleStallWatch();
        if (prootEngine != null) prootEngine.forceKill();   // K2GO-593: SIGTERM did not end proot
    }

    /**
     * Total bytes in the places where the module install writes, plus the pip files in the box /tmp
     * (a host folder), or -1 if none is there. A change is movement.
     */
    private long moduleWriteDirSize(String key) {
        if (debianRootfs == null) return -1L;
        java.util.List<File> dirs = new java.util.ArrayList<>();
        for (String r : org.appdevforall.k2go.install.domain.ModuleWritePlaces.of(key)) dirs.add(new File(debianRootfs, r));
        long total = -1L;
        for (File d : dirs) {
            if (d.isDirectory()) total = Math.max(total, 0L) + boundedDirSize(d, 20000);
        }
        File[] tmp = org.appdevforall.k2go.PRootEngine.boxTmpDir(this).listFiles(
                (dir, name) -> org.appdevforall.k2go.install.domain.ModuleWritePlaces.isInstallTmp(name));
        if (tmp != null) for (File t : tmp) {
            total = Math.max(total, 0L) + (t.isDirectory() ? boundedDirSize(t, 20000) : t.length());
        }
        return total;
    }

    /**
     * Iterative, file-capped directory size so a large tree can't make the poll expensive. Skips
     * links: a link can lead out of the folder, and that growth is not the install.
     */
    private static long boundedDirSize(File root, int fileCap) {
        long total = 0L; int count = 0;
        java.util.ArrayDeque<File> stack = new java.util.ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty() && count < fileCap) {
            File[] kids = stack.pop().listFiles();
            if (kids == null) continue;
            for (File k : kids) {
                if (count >= fileCap) break;
                try {
                    android.system.StructStat st = android.system.Os.lstat(k.getPath());
                    if (android.system.OsConstants.S_ISDIR(st.st_mode)) stack.push(k);
                    else if (android.system.OsConstants.S_ISREG(st.st_mode)) { total += st.st_size; count++; }
                } catch (android.system.ErrnoException ignored) {
                    // The file went away between the list and the read.
                }
            }
        }
        return total;
    }

    /**
     * ADFA-4900: build the maps runrole command from the wizard's per-layer selection. Translates
     * the selection into the maps role's local_vars (roles/maps/tasks/install_frontend.yml):
     * satellite/terrain "none" turns the layer off; search maps to maps_search_engine +
     * maps_search_static_db. Every var the role's iiab.ini step references is written so the play
     * never hits an undefined var. Values are validated against a fixed allowlist (D2); anything
     * unexpected falls back to a safe default. Uses sed-delete + echo (append-if-missing).
     */
    // ADFA-4900: the maps runrole command is a pure, unit-tested builder (MapsRunroleCommand).
    // K2GO-394: post-processing only -- dash-node downloaded the base maps first, so no handshake.
    private String mapsInstallCmd() {
        return org.appdevforall.k2go.install.domain.MapsRunroleCommand.build(
                mapsVector, mapsSat, mapsTerrain, mapsSearchOn);
    }

    /**
     * K2GO-394: download the selected base maps through dash-node BEFORE the maps runrole, then run
     * {@code onReady} (the runrole). The download goes through the durable job engine with the server
     * up -- the same resilient path as ZIMs (RestContentClient, type "basemaps") -- so a network drop
     * recovers ("Reconnecting n/5") instead of wedging an in-proot aria2c. When it finishes, the files
     * are at {@code /library/www/maps}, so the role's download tasks skip via {@code creates:} and it
     * only post-processes. The app resolves each selected layer to its mirror file name (the download
     * id) from the catalog; the box composes the URL (same split as kiwix).
     */
    private void downloadMapsBasemapsThenRun(String module, Runnable onReady) {
        org.appdevforall.k2go.redesign.MapsCatalog cat = new org.appdevforall.k2go.redesign.MapsCatalog(this);
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (org.appdevforall.k2go.maps.domain.MapsBasemapSelection.Layer layer
                : org.appdevforall.k2go.maps.domain.MapsBasemapSelection.layersToDelegate(mapsVector, mapsSat, mapsTerrain)) {
            String file = cat.fileFor(layer.group, layer.level);
            if (file != null) {
                ids.add(file);
            } else {
                // The catalog cannot resolve a SELECTED layer (drift between the bundled catalog and the
                // role's file map). It is not delegated -> the runrole downloads it in-proot. Log it so a
                // partial miss is visible, not silent.
                log("[maps] WARNING: no catalog file for " + layer.group + " " + layer.level
                        + "; it will download in-proot");
            }
        }
        // A null body (nothing to delegate, or the impossible JSON build failure) means run the role
        // directly and let its creates: fetch whatever is still missing.
        org.json.JSONObject body = null;
        if (!ids.isEmpty()) {
            try {
                body = new org.json.JSONObject().put("ids", new org.json.JSONArray(ids));
            } catch (org.json.JSONException e) {
                body = null;
            }
        }
        if (body == null) {
            log("[maps] no base-map files to pre-download; running the role");
            onReady.run();
            return;
        }
        log("[maps] downloading " + ids.size() + " base-map file(s) via dash-node: "
                + android.text.TextUtils.join(", ", ids));
        moduleDownload = new ModuleDownload(this, module, "basemaps", body, new ModuleDownload.Callback() {
            @Override public void onDone(org.json.JSONObject result) {
                moduleDownload = null;
                if (cancelled) return;
                log("[maps] base-map download complete; running the role");
                // Keep the runrole off the poll's main-thread callback (it reads assets / prefs).
                org.appdevforall.k2go.util.AppExecutors.get().io().execute(onReady);
            }
            @Override public void onError(String message) {
                moduleDownload = null;
                if (cancelled) return;
                failedModules.add(module);
                log("[Install] FAILED: " + module + " base-map download (" + message + ")");
                // Mirror the runrole onError: a download failure is a connectivity problem that would
                // fail the remaining modules too, so stop the batch rather than cascade through them.
                moduleQueue.clear();
                org.appdevforall.k2go.util.AppExecutors.get().io().execute(
                        () -> revertModuleInLocalVars(module, InstallService.this::finishModuleQueue));
            }
        }, this::log);
        moduleDownload.start();
    }

    /**
     * K2GO-593: the one rule for the install bar when a module starts, before its download (if it has
     * one) and before its role. A role with a task table starts the bar at 0%, so the install bar and
     * the download card show together (the maps pattern, K2GO-394); with no table the module runs with
     * no percent. The bar then moves only from the role's task stream.
     */
    private void postModuleStart(String module, int remaining, boolean hasTaskTable) {
        if (hasTaskTable) ModuleQueueRepository.get().postRunning(module, remaining, 0);
        else ModuleQueueRepository.get().postRunning(module, remaining);
    }

    /** The lines of the box's local_vars.yml, or an empty list when it cannot be read. */
    private java.util.List<String> readLocalVars() {
        // Not java.nio.file: it is API 26, and minSdk is 24.
        java.util.List<String> lines = new java.util.ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new java.io.FileInputStream(
                new File(debianRootfs, "etc/iiab/local_vars.yml")), java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) lines.add(line);
        } catch (Exception e) {
            return java.util.Collections.emptyList();
        }
        return lines;
    }

    /**
     * K2GO-593: download the Forgejo binary through dash-node (job "forgejo-bin") while the server is
     * still up, then run {@code then}. The box resolves the version and writes the file where the role
     * looks for it; the forgejo runrole pins that version, so its get_url skips the download and its GPG
     * check verifies the file. A failed download fails only Forgejo (Retry is offered) and the other
     * modules of the batch still install. No local_vars edit was made yet, so nothing is reverted.
     */
    private void downloadForgejoBinaryThen(Runnable then) {
        final String module = ForgejoBinaryPin.MODULE;
        org.json.JSONObject body;
        try {
            body = new org.json.JSONObject().put("ids", new org.json.JSONArray().put(module));
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);   // a literal body cannot fail
        }
        log("[forgejo] downloading the Forgejo binary via dash-node before the install");
        // The download is part of the Forgejo install: its row runs, opens the card, and can cancel.
        postModuleStart(module, Math.max(0, moduleQueue.size() - 1),
                !RunroleTables.tasksFor(this, org.appdevforall.k2go.deploy.domain.RoleNames.roleFor(module)).isEmpty());
        moduleDownload = new ModuleDownload(this, module, ForgejoBinaryPin.JOB_TYPE, body, new ModuleDownload.Callback() {
            @Override public void onDone(org.json.JSONObject result) {
                moduleDownload = null;
                if (cancelled) return;
                String version = result != null ? result.optString("version", "") : "";
                if (ForgejoBinaryPin.isVersion(version)) {
                    log("[forgejo] binary " + version + " is ready; the role uses it");
                } else {
                    log("[forgejo] WARNING: no valid version from the box; the role downloads the binary");
                    version = "";
                }
                forgejoPinVersion = version;
                org.appdevforall.k2go.util.AppExecutors.get().io().execute(then);
            }
            @Override public void onError(String message) {
                moduleDownload = null;
                if (cancelled) return;
                log("[Install] FAILED: " + module + " download (" + message + ")");
                failedModules.add(module);
                org.appdevforall.k2go.analytics.AnalyticsClient.with(InstallService.this).logModuleInstall(module, false);
                moduleQueue.remove(module);
                persistQueue();
                forgejoPinVersion = "";
                org.appdevforall.k2go.util.AppExecutors.get().io().execute(then);
            }
        }, this::log);
        moduleDownload.start();
    }

    /**
     * ADFA-4898: re-run the given proot module(s) after a failed batch — the user-confirmed Retry
     * (same ACTION_START_MODULES intent the provisioners fire). For maps it re-attaches this
     * session's retained layer selection. No auto-retry: only a user action calls this.
     */
    public static void retryModules(Context ctx, java.util.List<String> modules) {
        if (ctx == null || modules == null || modules.isEmpty()) return;
        // Go through ModuleProvisioner.startBatch (the same path the wishlist drain uses), so a retry
        // starts exactly like a drain. Maps keeps its retained per-layer selection by passing it as
        // extras.
        android.os.Bundle extras = null;
        if (modules.contains("maps") && sRetryMapsVector != null) {
            extras = new android.os.Bundle();
            extras.putString(EXTRA_MAPS_VECTOR, sRetryMapsVector);
            extras.putString(EXTRA_MAPS_SAT, sRetryMapsSat);
            extras.putString(EXTRA_MAPS_TERRAIN, sRetryMapsTerrain);
            extras.putBoolean(EXTRA_MAPS_SEARCH, sRetryMapsSearch);
        }
        org.appdevforall.k2go.redesign.ModuleProvisioner.startBatch(
                ctx, modules.toArray(new String[0]), extras);
    }

    private void finishModuleQueue() {
        if (finished) return;
        finished = true;
        stopModuleStallWatch();   // ADFA-4898 P4
        persistClearQueue();
        // ADFA-4842: clear the durable install guard BEFORE publishing DONE so the LibraryActivity
        // observer that restarts the server (canStartServer() requires !InstallGuard.isLive) is not
        // raced by teardown()'s later clear. teardown() clears it again (idempotent).
        org.appdevforall.k2go.InstallGuard.end(this);
        java.util.List<String> failed = new java.util.ArrayList<>(failedModules);
        ModuleQueueRepository.get().postDone(failed);
        // ADFA-4898: a module batch that finished with failures leaves a dismissible notification, so a
        // user who backgrounded the install learns it did not succeed and can reopen to Retry.
        if (!failed.isEmpty()) InstallNotifications.postModuleFailure(this, failed);
        teardown();
    }

    private void persistQueue() {
        InstallStateStore.saveQueue(this, moduleQueue);
    }

    private void persistClearQueue() {
        InstallStateStore.clearQueue(this);
    }

    // ---------------------------------------------------------------- dashboard rebuild (ADFA-5011)

    /** True while this service is running a dash-node rebuild (skips install-only analytics/finish). */
    private boolean rebuildMode = false;

    /** Drive DashboardRebuildRunner (pdsm stop -> preflight -> rebuild -> pdsm start) on the service's
     *  guarded, foreground lifecycle. Terminal states reuse finishSuccess()/fail() so the guard, the
     *  status window and teardown behave exactly like an install. */
    private void runDashboardRebuild() {
        new org.appdevforall.k2go.redesign.DashboardRebuildRunner(this, prootEngine, debianRootfs.getAbsolutePath())
                .start(new org.appdevforall.k2go.redesign.DashboardRebuildRunner.Callback() {
                    @Override public void onLog(String line) { log(line); }
                    @Override public void onPreflight(org.appdevforall.k2go.redesign.DashboardRebuildRunner.PreflightResult r) {
                        log("[rebuild] preflight ok=" + r.ok + " installed=" + r.installed + " available=" + r.available);
                    }
                    @Override public void onDone() { log("[rebuild] complete"); finishSuccess(); }
                    @Override public void onError(String reason) { log("[rebuild] error: " + reason); fail(reason); }
                });
    }

    // ---------------------------------------------------------------- terminal

    private void finishSuccess() {
        if (finished) return;
        finished = true;
        // ADFA-4811: clear the install guard BEFORE publishing SUCCESS, so the server may start for this
        // session — while the guard reads as a live install, isSystemInstalled is false and desired is
        // held DOWN (Holder.INSTALL), so nothing boots over a half-baked rootfs.
        org.appdevforall.k2go.InstallGuard.end(this);
        if (!resetMode && !moduleMode && !rebuildMode) {
            // ADFA-4466 Phase 1: operational analytics (no-op unless the operator opted in).
            org.appdevforall.k2go.analytics.AnalyticsClient.with(this)
                    .logInstallCompleted(tier != null ? tier.name() : null, true);
            // K2GO-648: the install asks for the box itself. A screen cannot: its observer sleeps while
            // the screensaver, another app or a dark screen covers it. Teardown comes after the ask, so
            // the watchdog can take over from this foreground service and its wakelock.
            org.appdevforall.k2go.env.ServerLifecycleReconciler reconciler =
                    org.appdevforall.k2go.env.ServerLifecycleReconciler.get();
            reconciler.setUserWantsOn(this, true);
            // K2GO-671: the random passwords of the new box are due. Stored before SUCCESS, so a process
            // death from here on keeps the job; FreshBoxPasswords does it when each service answers.
            org.appdevforall.k2go.auth.data.FreshBoxPasswords.arm(this);
            InstallProgressRepository.get().postSuccess();
            reconciler.requestReconcileNow(this::teardown);
            return;
        }
        InstallProgressRepository.get().postSuccess();
        teardown();
    }

    /**
     * A failure this operation cannot continue from.
     *
     * <p>ADFA-5119: it no longer clears the install marker when what failed was the rootfs build.
     * Clearing it there is what made a failed first install invisible — the app forgot an install had
     * been running, decided no system was expected, and opened an empty library. A process killed
     * mid-install skips {@link #teardown()} entirely and therefore keeps the marker, so the crash was
     * handled better than the failure. Keeping it makes the two agree, and the recovery path that
     * already exists picks it up: same predicate, same dialog, and its wording — "the setup was
     * stopped before it finished" — is already true for this case.
     */
    private void fail(String message) {
        if (finished) return;
        finished = true;
        // ADFA-5119 (review): the report offered at recovery reads the in-app log, so the reason has
        // to reach it. Log.w alone never did.
        log("[Install] failed: " + message);
        InstallProgressRepository.get().postFailed(message);
        teardown(!org.appdevforall.k2go.install.domain.AbandonedInstall.leavesNoSystem(work));
    }

    /**
     * ADFA-5105: destructive-run free-space preflight. This gate runs BEFORE the download, and the
     * pipeline then writes the compressed .tar.gz and the uncompressed tree, which coexist during
     * extraction — so the "needed" is the PEAK (compressed + uncompressed) for this tier+abi, from
     * RootfsCatalog (measured via ADFA-5110 when published, estimate otherwise). Returns true to
     * proceed; on a refusal it reports the shortfall through fail() and returns false so the caller
     * stops before wiping.
     *
     * @param wipesRootfsFirst the caller deletes the current rootfs (RootfsWipe) before the
     *     download (a reinstall, a reset): the space it holds counts as free. Only the caller
     *     knows this, so it says it here.
     */
    private boolean ensureSpaceForRootfs(boolean wipesRootfsFirst) {
        if (cancelled) return false;
        org.appdevforall.k2go.rootfs.data.RootfsCatalog cat =
                new org.appdevforall.k2go.rootfs.data.RootfsCatalog(this);
        org.appdevforall.k2go.rootfs.domain.RootfsTier rTier =
                (tier == null) ? org.appdevforall.k2go.rootfs.domain.RootfsTier.BASIC
                               : org.appdevforall.k2go.rootfs.domain.RootfsTier.valueOf(tier.name());
        long needed = cat.peakInstallBytes(rTier, cat.detectAbi());
        // Without this credit, a reinstall or a reset on a small disk was refused although it fits.
        long reclaimable = (wipesRootfsFirst && debianRootfs != null && debianRootfs.isDirectory())
                ? org.appdevforall.k2go.redesign.LibrarySize.totalBytes(debianRootfs) : 0L;
        org.appdevforall.k2go.storage.FreeSpacePreflight.Result pf =
                org.appdevforall.k2go.storage.FreeSpacePreflight.check(this, needed, reclaimable);
        log("[Install] space check: need=" + needed + " reclaimable=" + reclaimable
                + " ok=" + pf.ok + " short=" + pf.shortfallBytes);
        if (pf.ok) return true;
        fail(getString(R.string.install_error_no_storage) + " ("
                + org.appdevforall.k2go.util.ByteFormatter.toHuman(pf.amountToReport()) + ")");
        return false;
    }

    /**
     * ADFA-5118: resolve a smoothed ETA bucket (see EtaSmoother) to a short localized "time left"
     * string for the unified bar. Empty when unknown, "almost done" for bucket 0 (under a minute),
     * else "about N min left".
     */
    private String formatEta(int bucket) {
        if (bucket == org.appdevforall.k2go.install.domain.EtaSmoother.UNKNOWN) return "";
        if (bucket == 0) return getString(R.string.k2go_eta_almost);
        return getString(R.string.k2go_eta_min, bucket);
    }

    /**
     * ADFA-5119: stop the transfer and keep everything.
     *
     * <p>Deliberately narrow: only a running download can be paused. Pausing an extract or a
     * runrole would mean leaving a rootfs half-written on disk with no way to say so, which is the
     * opposite of what this ticket is for — the state must always be one we can name.
     */
    private void doPause() {
        if (finished || cancelled) return;
        // K2GO-394, K2GO-593: a module download pauses through dash-node, not the rootfs aria2 that the
        // checks below govern.
        ModuleDownload pauseDownload = moduleDownload;
        if (pauseDownload != null) {
            pauseDownload.pause();
            return;
        }
        if (!InstallProgressRepository.get().current().isRunning()) return;
        if (InstallProgressRepository.get().current().phase != InstallState.Phase.DOWNLOADING) {
            Log.i(TAG, "pause ignored: only a download can be paused");
            return;
        }
        // ADFA-5119 (review): and only the rootfs download. A scratch reset also reports DOWNLOADING,
        // but its listener does not implement onPaused() — the default is a no-op — so pausing it
        // killed aria2 and left that pipeline with no terminal at all: isRunning() true forever, the
        // marker held, the service alive. The reset route is out of scope for this ticket (see the
        // RESET note in AbandonedInstall), so the honest answer is to refuse rather than to teach a
        // second pipeline how to pause.
        if (work != org.appdevforall.k2go.install.domain.AbandonedInstall.Work.ROOTFS_BUILD) {
            Log.i(TAG, "pause ignored: only the rootfs download can be paused, not " + work);
            return;
        }
        // ADFA-5119: a pause tapped during the gap between attempts. There is no aria2 to signal, so
        // asking it to stop would latch a request that the next startDownload clears — the tap would
        // vanish. Drop the queued attempt and go to PAUSED here instead: the user asked to stop, and
        // nothing is running to argue with.
        if (pendingRetry != null) {
            cancelPendingRetry();
            softAttempts = 0;
            InstallProgressRepository.get().postPaused(
                    InstallProgressRepository.get().current().percent);
            releaseHardwareLocks();
            updateNotification(getString(R.string.k2go_dl_paused_notif) + "  ·  "
                    + InstallProgressRepository.get().current().percent + "%");
            return;
        }
        if (aria2Manager != null) aria2Manager.pauseDownload();
        // The state is posted by the listener's onPaused(), not here: aria2 has to actually stop
        // first, and it is the one that knows when that happened.
    }

    /**
     * ADFA-5119: hold the operation open on a stop we did not choose.
     *
     * <p>Deliberately does NOT set {@code finished} and does NOT call {@link #teardown()}: the
     * install has not ended, so the marker stays, the service stays in the foreground, and Retry and
     * Cancel both stay reachable. What it does release is the hardware locks — a stop like this can
     * sit there as long as a pause, and a wake lock held over nothing drains the battery.
     */
    private void softFail(org.appdevforall.k2go.download.domain.Aria2Exit.Kind kind, String detail) {
        int percent = InstallProgressRepository.get().current().percent;

        // ADFA-5119: try again ourselves first, in the open. aria2's own budget was cut to one try
        // (see Aria2Manager) precisely so this loop could exist where the user can see it: the old
        // five silent retries were the same waiting, spent behind a frozen number.
        DownloadRetryPolicy.Decision retry = DownloadRetryPolicy.decide(softAttempts);
        if (retry.action == DownloadRetryPolicy.Action.RETRY) {
            softAttempts = retry.attempt;
            String line = attemptNote();
            Log.w(TAG, "download stopped (" + kind + ") at " + percent + "%: " + detail
                    + " — automatic " + line);
            // ADFA-5119 (review): into the in-app log too. Nothing on the download path was writing
            // there — log() is only called for Ansible and Kiwix output — so the failure report
            // offered at recovery was sending the tail of the PREVIOUS session's server log: useless
            // for the failure it was offered on, and capable of carrying unrelated output into a bug
            // report. These are the lines that describe what actually happened.
            log("[Download] stopped (" + kind + ") at " + percent + "%: " + detail
                    + " — retrying, attempt " + softAttempts + " of " + DownloadRetryPolicy.MAX_ATTEMPTS);
            InstallProgressRepository.get().postRetrying(percent, line);
            updateNotification(line);
            long delay = retry.delayMs;
            cancelPendingRetry();
            pendingRetry = () -> {
                pendingRetry = null;
                if (finished || cancelled) return;
                startRootfsDownload();
            };
            heldHandler.postDelayed(pendingRetry, delay);
            return;
        }

        // Out of attempts. The decision is the user's now, and it stays theirs.
        String line = getString(softFailLine(kind));
        Log.w(TAG, "download held after " + DownloadRetryPolicy.MAX_ATTEMPTS + " attempts, last stop " + kind
                + " at " + percent + "%: " + detail);
        log("[Download] held after " + DownloadRetryPolicy.MAX_ATTEMPTS + " attempts at " + percent
                + "%, last stop " + kind + ": " + detail);
        InstallProgressRepository.get().postSoftFailed(percent, line);
        releaseHardwareLocks();
        updateNotification(line);
        beginHeldWindow();
    }

    /**
     * ADFA-5119: the minute in which the download waits for a person, and what happens if none comes.
     *
     * <p>A held state with no expiry is the dead end this ticket exists to close, wearing different
     * clothes: an unattended install that drops at 3 a.m. would sit on SOFTFAILED forever, holding the
     * marker and a foreground service, and the owner would find it exactly as they left it. So the
     * window runs out and the operation fails to recovery, where there is a decision to make.
     *
     * <p><b>But it is cancelled the moment somebody is actually there.</b> If the user touches the
     * screen the window is dropped and the state holds indefinitely — taking a choice away from
     * someone who is mid-thought would be worse than the stall. That is also why nothing draws a
     * countdown: the only person who could read it is the person whose presence stops it.
     *
     * <p>Lifecycle: started here, cancelled by {@link #ACTION_USER_PRESENT} or by leaving the phase,
     * and it lives in the service rather than the Activity on purpose — the Activity can be paused or
     * gone while the service still owns the phase. If the process is killed inside the window the
     * timer dies with it and the install marker takes over, which is the same recovery this would
     * have routed to.
     */
    /**
     * ADFA-5119: "Reconnecting… 2 of 3", or empty on an ordinary first attempt.
     *
     * <p>One place builds it and every post during a retried download carries it, so it cannot be
     * wiped by whichever path happens to report next — which is what went wrong when it lived on the
     * detail row and the profiler posted over it.
     */
    private String attemptNote() {
        if (softAttempts <= 0) return "";
        return getString(R.string.k2go_dl_attempt, softAttempts, DownloadRetryPolicy.MAX_ATTEMPTS);
    }

    private void beginHeldWindow() {
        cancelHeldWindow();
        heldExpiry = () -> {
            heldExpiry = null;
            if (finished || cancelled) return;
            if (!InstallProgressRepository.get().current().isSoftFailed()) return;
            Log.i(TAG, "held window expired with nobody watching — failing through to recovery");
            fail(getString(softFailLine(lastStopKind)));
        };
        heldHandler.postDelayed(heldExpiry, HELD_WINDOW_MS);
    }

    /** ADFA-5119: drop a retry that has been scheduled but not started. */
    private void cancelPendingRetry() {
        if (pendingRetry != null) {
            heldHandler.removeCallbacks(pendingRetry);
            pendingRetry = null;
        }
    }

    private void cancelHeldWindow() {
        if (heldExpiry != null) {
            heldHandler.removeCallbacks(heldExpiry);
            heldExpiry = null;
        }
    }

    /**
     * The user-facing line for a stop we did not choose.
     *
     * <p>Mapped from {@code Kind} rather than passing {@code Aria2Exit.label()} through: that method
     * says outright that it is a stable English phrase for logs, so putting it on screen would ship
     * untranslated text to 35 locales. It names the cause only — the button beside it already says
     * what to do about it.
     */
    private static int softFailLine(org.appdevforall.k2go.download.domain.Aria2Exit.Kind kind) {
        if (kind == org.appdevforall.k2go.download.domain.Aria2Exit.Kind.STALLED) {
            return R.string.k2go_dl_soft_slow;
        }
        if (kind == org.appdevforall.k2go.download.domain.Aria2Exit.Kind.TRANSIENT) {
            return R.string.k2go_dl_soft_lost;
        }
        return R.string.k2go_dl_soft_stopped;
    }

    /**
     * ADFA-5119: pick the download back up. aria2 continues from the control file it kept.
     *
     * <p>One entry point for both labels, because Pause/Resume and a stop/Retry are the same two
     * events in the same order — the only difference is who stopped it, and that difference is
     * already spent by the time we get here.
     */
    private void doResume() {
        if (finished || cancelled) return;
        // K2GO-394, K2GO-593: resume a module download through dash-node (aria2 --continue).
        ModuleDownload resumeDownload = moduleDownload;
        if (resumeDownload != null) {
            resumeDownload.resume();
            return;
        }
        if (!InstallProgressRepository.get().current().isHeld()) return;
        // ADFA-5119 (review): leave the held state FIRST, and it is not cosmetic. Nothing posted a new
        // state until aria2's first progress line, which is after the metalink fetch and the two
        // six-second stack probes — ten seconds or more in which the button still read "Resume". A
        // second tap passed the guard above and started a second aria2 over the same partial file,
        // overwrote aria2Process so the first became unkillable, and took a second wake lock without
        // releasing the first.
        //
        // Posting the state is the debounce, rather than a private "resuming" flag: isHeld() goes
        // false, so this method's own guard refuses the second tap, and the state model keeps being
        // the single place that knows whether the download is moving. A flag would be a second one.
        InstallProgressRepository.get().postDownloading(
                InstallProgressRepository.get().current().percent, "");
        // A manual retry is a fresh decision, so it gets a fresh budget — and the window it was
        // waiting on has been answered.
        cancelHeldWindow();
        softAttempts = 0;
        acquireHardwareLocks();
        // The URL is derived from the tier and arch fields, so re-entering the download step is all
        // it takes; its reconcile step finds the .aria2 control file and continues from there.
        startRootfsDownload();
    }

    /**
     * ADFA-5119: stop the operation and give up on it.
     *
     * <p>Cancel is not the loud twin of Pause. Pause keeps the partial file and the decision behind
     * it; Cancel gives up both, which is why it is the control that asks for confirmation. What it
     * has to undo depends on what was running — {@code AbandonedInstall} answers that — and only the
     * rootfs build leaves the device with nothing to boot.
     *
     * <p>The other two paths keep their existing behaviour to the letter, including reporting as
     * FAILED with a "cancelled" message. That reads wrong and it is: a cancellation is a choice, not
     * a failure. It is left alone because the legacy screens that render those two branches key off
     * {@code case FAILED} to re-enable their buttons, and correcting the phase without correcting
     * those screens would leave a button stuck mid-progress. The boot gate — the surface this ticket
     * is about — gets the honest phase.
     */
    private void doCancel() {
        if (finished) return;
        cancelled = true;
        finished = true;
        try {
            if (aria2Manager != null) aria2Manager.stopDownload();
            // ADFA-5119 (review): stop tar BEFORE the cleanup deletes the tree it is writing into.
            // Without this the rm -rf below raced a live extraction and the surviving directory was
            // adopted by the next install's non-destructive guard — a "successful" boot over a wreck.
            if (extractor != null) extractor.stopExtraction();
        } catch (Exception ignored) {
        }
        if (moduleMode) {
            // ADFA-4898 P5: user-confirmed cancel of a running module install. Kill the in-flight runrole
            // and its box processes (forceKill below), roll back that
            // module's speculative <mod>_install so a cancel is not left looking installed, and surface it
            // as failed so the existing per-module Retry is offered immediately. Ordering mirrors
            // finishModuleQueue: clear InstallGuard BEFORE postDone so the server-restart observer (the
            // server was pdsm-stopped for the runroles) is not raced by teardown's later clear.
            // K2GO-593: during pdsm stop no module is current yet; the cancel stops the first one.
            final String running = ModuleQueueRepository.get().current().currentModule;
            // K2GO-593: a cancel during the download before the stop cancels the module that downloads.
            final ModuleDownload downloading = moduleDownload;
            final String cur = running != null ? running
                    : downloading != null ? downloading.module()
                    : (moduleQueue != null ? moduleQueue.peek() : null);
            stopModuleStallWatch();   // ADFA-4898 P4
            // K2GO-593: SIGKILL, not SIGTERM. On SIGTERM proot stayed up and the runrole kept downloading.
            if (prootEngine != null) prootEngine.forceKill();
            if (failedModules == null) failedModules = new java.util.ArrayList<>();
            // K2GO-593: the user stopped it, so it is not an error; only earlier real failures notify.
            final java.util.List<String> realFailures = new java.util.ArrayList<>(failedModules);
            if (cur != null && !failedModules.contains(cur)) failedModules.add(cur);
            final java.util.List<String> failedSnapshot = new java.util.ArrayList<>(failedModules);
            final Runnable finishCancel = () -> {
                persistClearQueue();
                org.appdevforall.k2go.InstallGuard.end(this);
                ModuleQueueRepository.get().postCanceled(failedSnapshot, cur);
                if (!realFailures.isEmpty()) InstallNotifications.postModuleFailure(this, realFailures);
                teardown();
            };
            if (cur != null) revertModuleInLocalVars(cur, finishCancel);   // best-effort rollback, then finish
            else finishCancel.run();
            return;
        }
        if (!org.appdevforall.k2go.install.domain.AbandonedInstall.leavesNoSystem(work)) {
            InstallProgressRepository.get().postFailed(getString(R.string.install_msg_cancelled));
            teardown();
            return;
        }
        // The cleanup deletes files and writes preferences, and doCancel runs on the main thread
        // (onStartCommand). The flags above already stopped the pipeline, so the work below can take
        // as long as it needs — and CANCELLED is posted only once it is really done, because the
        // observer navigates on that post and the next screen reads what this writes.
        new Thread(this::forgetTheAbandonedSystem, "install-abandon").start();
    }

    /**
     * ADFA-5119: erase every trace of a system the user decided not to build.
     *
     * <p>Four things claimed that system existed or was about to. Leaving any one of them behind is
     * a specific bug, not untidiness:
     *
     * <ol>
     *   <li><b>The partial tarball and its {@code .aria2} control file.</b> Gigabytes, and the whole
     *       point of the control file is that a later run continues from it — which is right after a
     *       Pause and wrong after a Cancel, where the next run may be a different tier entirely.</li>
     *   <li><b>A half-written rootfs.</b> If the cancel arrived during extraction, the rootfs
     *       directory already exists while being useless, and the next install's non-destructive
     *       guard (ADFA-4725) would see it, skip the extract and boot the wreck.</li>
     *   <li><b>The download sessions and the pending wishlists</b>, through ADFA-5070's one door, so
     *       the content chosen for the tier being given up is not drained into the next one.</li>
     *   <li><b>{@code installed_tier}</b>, which a later "Get more" reads to size content against a
     *       system that was never installed.</li>
     * </ol>
     *
     * <p>There used to be a fifth: {@code setup_complete} → false, which was what kept the promise that
     * no path ends in the app with no system. ADFA-5137 deleted the flag, so the promise is now kept by
     * not having anything to unset — the launch asks whether a rootfs, an install or a deep operation
     * is there, and after this cleanup none of the three is.
     *
     * <p>The install marker is a sixth, and it is already handled — {@link #teardown()} clears it on
     * every clean terminal. Left set, the next launch would open in damaged-system recovery over a
     * system nobody asked for.
     *
     * <p>Deliberately noisy in the log, for the same reason as {@code ContentStateInvalidator}:
     * discarding a user's gigabytes and their choices is not a detail, and the log is the only record
     * of it there is.
     */
    private void forgetTheAbandonedSystem() {
        Log.i(TAG, "install abandoned by the user — discarding the partial download and the decision");
        try {
            // 1. The transfer. The whole directory: aria2 leaves the tarball, the control file and
            // the network profiler's probe files in it, and it is recreated on the next download.
            File downloads = (iiabRootDir != null) ? new File(iiabRootDir, "downloads")
                                                   : new File(SystemStateEvaluator.rootfsBaseDir(this), "downloads");
            if (downloads.exists()) {
                ProcessRunner.Result rm = ProcessRunner.run(
                        new String[]{"rm", "-rf", downloads.getAbsolutePath()});
                if (!rm.isSuccess()) Log.w(TAG, "could not remove the partial download: " + rm.output);
            }

            // 2. A rootfs that only got half written. By the time `work` is ROOTFS_BUILD there is no
            // system worth keeping, so anything here is wreckage by definition.
            if (debianRootfs != null && debianRootfs.exists()) {
                org.appdevforall.k2go.install.data.RootfsWipe.wipe(debianRootfs, "abandoned install");
            }

            // 3. Sessions and orders, through the single door (ADFA-5070/5074). Enumerating the
            // stores here instead is exactly how the module ones came to be missed once already.
            org.appdevforall.k2go.system.data.ContentStateInvalidator.replacementStarting(this,
                    org.appdevforall.k2go.system.domain.SystemReplacement.Cause.ABANDONED_INSTALL);
            org.appdevforall.k2go.system.data.ContentStateInvalidator.replacementSucceeded(this,
                    org.appdevforall.k2go.system.domain.SystemReplacement.Cause.ABANDONED_INSTALL);

            // 4. The recorded tier, and last on purpose. If the process is killed part-way
            // through this method, everything above it is disposable wreckage and the install marker
            // is still set, so the next launch enters damaged-system recovery — which offers a
            // reinstall. Clearing setup_complete first and dying here would instead send the user to
            // the wizard while the marker still says an install is running.
            //
            // commit(), not apply(): the state posted below sends the UI to the tier selection
            // immediately, and an asynchronous write would race it.
            //
            // ADFA-5119 added a setup_complete → false here and called itself the first writer of
            // false among five. ADFA-5137 removed the flag altogether, so there is nothing to unset:
            // the marker cleared by teardown() and the absent rootfs now say the same thing between
            // them, and they cannot disagree with each other the way the flag could disagree with both.
            InstallStateStore.clearInstalledTier(this);
        } catch (Exception e) {
            // Never leave the UI waiting because a cleanup step failed: the state below is what
            // releases the boot gate, so it is posted either way and the failure is logged.
            Log.w(TAG, "abandon cleanup did not complete", e);
        }
        InstallProgressRepository.get().postCancelled();
        teardown();
    }

    private void teardown() {
        teardown(true);
    }

    /**
     * @param clearMarker ADFA-4811 clears the durable install marker on a clean terminal, because a
     *                    process killed mid-install skips this method and the marker left behind is
     *                    what tells the next launch to stand back. ADFA-5119 adds the one case where
     *                    a clean terminal must behave like the kill: a failed rootfs build ends with
     *                    no system, so forgetting that an install happened is exactly what let the
     *                    app open an empty library. Success, cancellation and every module or reset
     *                    path still pass true — a cancellation has already removed the residue and
     *                    removed the residue and left no rootfs, so it needs no marker to say so.
     */
    private void teardown(boolean clearMarker) {
        // ADFA-5119: nothing to wait for once this is over — neither the window nor a queued attempt.
        cancelHeldWindow();
        cancelPendingRetry();
        // K2GO-394, K2GO-593: cancel an in-flight module download (the box removes its partial).
        ModuleDownload md = moduleDownload;
        if (md != null) { md.cancel(); moduleDownload = null; }
        ModuleDownloadRepository.get().clear();
        if (clearMarker) {
            org.appdevforall.k2go.InstallGuard.end(this);
        } else {
            Log.i(TAG, "install marker kept: this failure leaves no system, so the next launch"
                    + " must offer recovery rather than an empty library");
        }
        releaseHardwareLocks();
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        // Safety net: if the process is torn down without a clean terminal, do not
        // leave the repository stuck in a running state.
        if (!finished) {
            if (moduleMode) ModuleQueueRepository.get().postIdle();
            else InstallProgressRepository.get().postIdle();
        }
        // ADFA-4895: drop the network trigger so the app-scoped NetworkStateLiveData singleton does
        // not retain this destroyed service (and so its ConnectivityManager callback is released once
        // no one else is observing).
        NetworkStateLiveData.get(this).removeObserver(networkResumeObserver);
        releaseHardwareLocks();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------------------------------------------------------------- helpers

    private void postProvisioning(String message) {
        InstallProgressRepository.get().postProvisioning(message);
        updateNotification(message);
    }

    private void log(String line) {
        Log.i(TAG, line);
        // ADFA-4640: capture into the app-scoped log (same process) so install/Ansible
        // output is never lost regardless of which fragment/tab is on screen.
        org.appdevforall.k2go.LogRepository.get().append(line);
        Intent i = new Intent(ACTION_INSTALL_LOG);
        i.setPackage(getPackageName());
        i.putExtra(EXTRA_LINE, line);
        sendBroadcast(i);
    }

    private void invalidateModuleStateTrust() {
        InstallStateStore.markModuleStateUntrusted(this);
    }

    private InstallationPlanner.Tier parseTier(String name) {
        if (name != null) {
            try {
                return InstallationPlanner.Tier.valueOf(name);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return InstallationPlanner.Tier.BASIC;
    }

    private void acquireHardwareLocks() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "IIAB:InstallWakeLock");
            wakeLock.acquire();
        }
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "IIAB:InstallWifiLock");
            wifiLock.acquire();
        }
    }

    private void releaseHardwareLocks() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
            wakeLock = null;
        }
        if (wifiLock != null && wifiLock.isHeld()) {
            wifiLock.release();
            wifiLock = null;
        }
    }

    private Notification buildNotification(String text) {
        // installPipeline is the Service mode fact the builder cannot know (true only for the rootfs
        // install, not a module queue / reset / dashboard rebuild); the state decides the action.
        boolean installPipeline = !moduleMode && !resetMode && !rebuildMode;
        return InstallNotifications.buildOngoing(this, text, installPipeline,
                InstallProgressRepository.get().current());
    }

    private void updateNotification(String text) {
        if (finished) return;
        // ADFA-4919: update via startForeground (like a fresh foreground post), NOT
        // NotificationManager.notify(). notify() re-posts the notification as a regular one and drops
        // the foreground-service protection (FLAG_NO_CLEAR), which let the user SWIPE the install
        // notification away mid-proot-install. Re-asserting startForeground keeps it the FGS
        // notification -> ongoing / non-dismissible, matching the terminal's protected notification.
        new Handler(Looper.getMainLooper()).post(() -> {
            if (finished) return;
            startForeground(InstallNotifications.ONGOING_ID, buildNotification(text));
        });
    }
}
