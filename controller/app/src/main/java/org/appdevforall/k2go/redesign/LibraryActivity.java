package org.appdevforall.k2go.redesign;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.navigation.NavigationBarView;
import org.appdevforall.k2go.R;
import org.appdevforall.k2go.ServerController;
import org.appdevforall.k2go.ServerStateRepository;
import org.appdevforall.k2go.hotspot.LocalHotspotManager;
import org.appdevforall.k2go.install.presentation.InstallProgressRepository;
import org.appdevforall.k2go.install.presentation.InstallState;
import org.appdevforall.k2go.system.data.PendingContent;

/**
 * New content-first UI shell (ADFA-4725). Owns the server lifecycle for the new UI:
 * starts the status poll, auto-starts the stack if it is down, and shows a boot gate
 * (Lottie) that flips to OPEN once the server is reachable.
 * Phase 2 = runtime gate. Content cards, wizard and Step-2 land in later phases.
 */
public class LibraryActivity extends AppCompatActivity
        implements ServerController.Host, org.appdevforall.k2go.ui.EdgeToEdge.SelfManaged {

    private static final String TAG = "K2Go-Library";
    private static final long GATE_SAFETY_MS = 25000L;
    /** Nothing installed → nothing to boot: dismiss the gate promptly instead of waiting. */
    private static final long NO_SYSTEM_GATE_MS = 900L;
    // K2GO-448: the rootfs install shows two measured bars (download, then verify+extract); one source
    // for the count so both stage labels below agree. PROVISIONING is an unnumbered spinner, not a bar.
    private static final int ROOTFS_INSTALL_STAGES = 2;
    /** Set by the Setup "Download" so the gate waits for the install to finish, not a timeout. */
    public static final String EXTRA_INSTALLING = "installing";
    // K2GO-391: the disk guard's notification opens this activity with a pre-filled report to send.
    public static final String EXTRA_DISK_GUARD_REPORT = "disk_guard_report";
    /** ADFA-4777: preselect a bottom-nav tab on launch (e.g. from the wizard's "Copy from a phone"). */
    public static final String EXTRA_TAB = "tab";
    /**
     * ADFA-5137: the caller knows there is no system and is bringing the user here to get one.
     *
     * <p>Only the wizard's "Copy from a phone" sets it. That choice has to land on the Clone tab with
     * nothing installed and nothing yet in flight, which is precisely the state that otherwise sends
     * the user back to the wizard — so before this ticket the wizard wrote {@code setup_complete} to
     * get past the check, and that lie is the entrance to findings 3 and 5.
     *
     * <p>An Intent extra rather than a stored fact — but its lifetime is the <b>task record</b>, not
     * this navigation, and the difference is worth stating because a first draft of this comment got it
     * wrong in both directions. Android replays the launching Intent when the process is killed and the
     * task is restored, so the extra survives that; swiping the task away is what ends it. And
     * {@code onNewIntent} calls {@code setIntent}, so a later arrival carrying no {@code settingUp}
     * replaces it. Both outcomes are truthful — the user lands on Home, which since ADFA-5137 has a
     * labelled way to install a system — but nobody should read this as "it dies when you navigate".
     */
    public static final String EXTRA_SETTING_UP = "settingUp";
    private boolean installing = false;

    /** ADFA-4799: bottom bar (compact) and rail (medium/expanded) share the NavigationBarView
     *  API and the same menu; we just toggle which one is visible by window width. */
    private static final int MEDIUM_MIN_DP = 600;
    private static final String STATE_TAB = "k2go_tab";
    private NavigationBarView bottomNav, railNav;
    private int currentTab = R.id.nav_library;
    private boolean navSyncing = false;

    private ServerController serverController;

    private LottieAnimationView bootGate;
    /** K2GO-553: covers the gate or the open Library while a launch makes the per-box values. */
    private org.appdevforall.k2go.boxidentity.presentation.PreparingSystemScreen preparing;
    private View installProgress;
    private android.widget.TextView installStatus, installDetail, installPercent, installEta;
    private android.widget.TextView bootVersion;
    // ADFA-4895: the three-column row, shown only once the transfer is really running.
    private android.widget.TextView dlPercent, dlRate, dlEta;
    private View downloadRow;
    private View installPercentRow;   // ADFA-5118: the %/ETA weighted-column row
    // ADFA-5119: the two controls that end the wait. One button, three labels; one confirmation.
    private View dlActions;
    private com.google.android.material.button.MaterialButton dlToggle, dlCancel;
    private android.widget.ProgressBar installBar;
    private boolean gateDismissed = false;
    private boolean closing = false;
    private boolean closedDone = false;
    private volatile boolean hotspotTornDown = false;   // K2GO-470: set when the turn-off hotspot teardown confirms
    private boolean recovering = false;   // ADFA-4919 (2c-ii): checking a possibly-damaged killed install
    /** ADFA-5119: a failure left no system — nothing may open the door until the user chooses. */
    private boolean gateHeldForRecovery = false;
    /** ADFA-5119: the service has been told a person is here; it only needs telling once per hold. */
    private boolean userPresenceSent = false;

    // ADFA-4984: own the OTA self-updater (revived; entry point is Settings -> About). We forward the
    // DownloadManager receiver via onResume/onPause and run one silent auto-check per launch.
    private org.appdevforall.k2go.update.presentation.UpdateController updateController;
    private boolean otaAutoChecked = false;
    private boolean onlineChoiceAsking = false;   // K2GO-588: the one-time question is showing
    /** K2GO-552: the admin-password notice runs once per launch, once the library is usable. */
    private boolean authNoticeChecked = false;

    // ADFA-4837/4947: animated "..." on the boot status + extract-detail lines.
    private org.appdevforall.k2go.util.EllipsisAnimator bootEllipsis;
    private org.appdevforall.k2go.util.EllipsisAnimator readingEllipsis;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        observeSecurePasswords();

        // ADFA-5137: nothing here and nothing coming? Run the first-run wizard, then it routes back.
        //
        // This used to read setup_complete, a flag written when an install STARTED and cleared by
        // nobody — so it could say "set up" while the device had no system, and then this branch
        // routed past the wizard forever. That pair is findings 3 and 5 of state-spine.svg. The
        // question was never "did setup happen": it is "is there a system, or one on the way", and
        // that is answerable from the disk and the two markers, none of which can drift from what
        // they describe.
        boolean broughtHereToSetUp = getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_SETTING_UP, false);
        if (!broughtHereToSetUp
                && !org.appdevforall.k2go.system.data.SystemFactsReader.hereOrOnTheWay(this)) {
            startActivity(new Intent(this, WizardActivity.class));
            finish();
            return;
        }

        setContentView(R.layout.activity_library);

        // ADFA-4984: OTA self-updater, active on the library screen. The manual entry lives in
        // Settings -> About; onResume runs one silent check and wires the download receiver.
        // K2GO-403: the fdroid build ships no in-app OTA (F-Droid forbids self-install). Leaving the
        // controller null keeps every OTA path off, since all call sites already null-guard it.
        if (org.appdevforall.k2go.BuildConfig.OTA_ENABLED) {
            updateController = new org.appdevforall.k2go.update.presentation.UpdateController(this);
        }

        bottomNav = findViewById(R.id.k2go_bottom_nav);
        railNav = findViewById(R.id.k2go_nav_rail);
        // K2GO-439: targetSdk 35 forces edge-to-edge. The boot-gate overlay is a sibling and stays
        // full-screen. K2GO-700: the content column is the one owner of the bottom inset, because on a
        // wide screen the rail replaces the tab bar and a tablet keeps the navigation bar at the bottom.
        // Material's tab bar adds the inset to its own padding in code (no attribute stops it), so its
        // listener is replaced with one that does nothing.
        org.appdevforall.k2go.ui.EdgeToEdge.padTop(findViewById(R.id.k2go_nav_host));
        org.appdevforall.k2go.ui.EdgeToEdge.padSides(findViewById(R.id.k2go_shell));
        org.appdevforall.k2go.ui.EdgeToEdge.padBottom(findViewById(R.id.k2go_content_column));
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(bottomNav, (v, insets) -> insets);
        // K2GO-643: the space under the content changes when an inset arrives or the tab bar shows or
        // hides, which can be after the button was placed.
        findViewById(R.id.k2go_nav_host).addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (gateDismissed && b != ob) v.post(this::placeFeedbackFab);
        });
        // K2GO-439: the install overlay is a sibling of the content container (not inside it), so inset
        // its bottom too, else its controls draw under the navigation bar during install.
        org.appdevforall.k2go.ui.EdgeToEdge.padBottom(findViewById(R.id.k2go_install_progress));
        NavigationBarView.OnItemSelectedListener navListener = item -> {
            if (!navSyncing) {
                currentTab = item.getItemId();
                showTab(currentTab);
                syncSelection(currentTab);
            }
            return true;
        };
        bottomNav.setOnItemSelectedListener(navListener);
        railNav.setOnItemSelectedListener(navListener);
        applyNavForWidth();

        currentTab = (savedInstanceState != null)
                ? savedInstanceState.getInt(STATE_TAB, R.id.nav_library)
                : getIntent().getIntExtra(EXTRA_TAB, R.id.nav_library);   // ADFA-4777
        // ADFA-4957/4960: a live clone is app-scoped — RECEIVE in SyncProgressRepository, SEND in
        // CloneSendSession. On a plain reopen (no explicit tab requested) land on the Clone tab so
        // CloneFragment re-binds to the in-progress transfer/share instead of showing Home.
        if (savedInstanceState == null && !getIntent().hasExtra(EXTRA_TAB)
                && (org.appdevforall.k2go.sync.presentation.SyncProgressRepository.get().isActive()
                    || CloneSendSession.isActive())) {   // ADFA-4960: also a live SEND
            currentTab = R.id.nav_clone;
        }
        // A recreate (theme, language, process restore) keeps the fragments and the back stack that
        // FragmentManager restored, so an open Settings sub-screen comes back with its whole path.
        if (savedInstanceState == null) showTab(currentTab);
        syncSelection(currentTab);

        bootGate = findViewById(R.id.k2go_boot_gate);
        preparing = new org.appdevforall.k2go.boxidentity.presentation.PreparingSystemScreen(
                findViewById(R.id.k2go_preparing), this,
                new org.appdevforall.k2go.boxidentity.presentation.PreparingSystemScreen.Host() {
                    // Gate up or already open: a launch after an install can start with the Library
                    // on screen. "begin" only comes from an environment launch, never mid-close.
                    @Override public boolean canCover() { return !closing; }
                    // Themed surface, not the gate's fixed light paper.
                    @Override public void onShown() { setGateStatusBar(false); }
                    @Override public void onHidden() { if (!gateDismissed) setGateStatusBar(true); }
                });
        installProgress = findViewById(R.id.k2go_install_progress);
        installStatus = findViewById(R.id.k2go_install_status);
        installBar = findViewById(R.id.k2go_install_bar);
        installDetail = findViewById(R.id.k2go_install_detail);
        bootVersion = findViewById(R.id.k2go_boot_version);
        installPercentRow = findViewById(R.id.k2go_install_percent_row);
        installPercent = findViewById(R.id.k2go_install_percent);
        installEta = findViewById(R.id.k2go_install_eta);
        downloadRow = findViewById(R.id.k2go_download_row);     // ADFA-4895
        dlPercent = findViewById(R.id.k2go_download_percent);
        dlRate = findViewById(R.id.k2go_download_rate);
        dlEta = findViewById(R.id.k2go_download_eta);
        // ADFA-5119: Pause / Resume (one button) and Cancel (the one that asks first).
        dlActions = findViewById(R.id.k2go_dl_actions);
        dlToggle = findViewById(R.id.k2go_dl_toggle);
        dlCancel = findViewById(R.id.k2go_dl_cancel);
        dlToggle.setOnClickListener(v -> onDownloadToggle());
        dlCancel.setOnClickListener(v -> confirmCancelDownload());
        bootEllipsis = new org.appdevforall.k2go.util.EllipsisAnimator(installStatus);
        readingEllipsis = new org.appdevforall.k2go.util.EllipsisAnimator(installDetail);
        // ADFA-4915: extract detail is one middle-ellipsized line so long file names never overlap.
        installDetail.setMaxLines(1);
        installDetail.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        // ADFA-4986: also treat a live install as "installing" even when re-entered WITHOUT the extra
        // (tapping the install notification, or a relaunch). isRunning() covers DOWNLOADING/EXTRACTING/
        // PROVISIONING. Otherwise the gate takes the normal-boot path and its autostart/safety timers
        // start the server and OPEN over a system that is still provisioning -> a broken library.
        installing = getIntent().getBooleanExtra(EXTRA_INSTALLING, false)
                || InstallProgressRepository.get().current().isRunning();
        // The Lottie has a text layer (OPEN/CLOSED sign). Use the system typeface (Noto-based,
        // global script fallback) so localized words render in any language; a TextDelegate maps
        // the OPEN/CLOSED source text to the localized @string values.
        final android.graphics.Typeface signFont =
                android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        bootGate.setFontAssetDelegate(new com.airbnb.lottie.FontAssetDelegate() {
            @Override
            public android.graphics.Typeface fetchFont(String fontFamily) {
                return signFont;
            }
        });
        com.airbnb.lottie.TextDelegate signText = new com.airbnb.lottie.TextDelegate(bootGate);
        signText.setText("OPEN", getString(R.string.k2go_sign_open));
        signText.setText("CLOSED", getString(R.string.k2go_sign_closed));
        bootGate.setTextDelegate(signText);
        if (!reduceMotion()) {
            // K2GO-693: a long translated word gets a smaller size, so it stays inside the board.
            org.appdevforall.k2go.bootgate.presentation.SignLabelSize.apply(bootGate, signFont,
                    getString(R.string.k2go_sign_open), getString(R.string.k2go_sign_closed));
            bootGate.setAnimation(R.raw.library_animation);
            bootGate.setMinAndMaxFrame("A_ENTRY_LOOP");
            bootGate.setRepeatCount(LottieDrawable.INFINITE);
            bootGate.playAnimation();
        }
        // The boot gate owns the screen now; keep the status-bar icons dark so they stay visible on
        // its fixed light paper in dark theme. onServerReady restores the theme default.
        setGateStatusBar(true);

        // If the user skipped install there is no rootfs/server to wait for; the gate would
        // otherwise burn the full safety timeout. Detect it and dismiss quickly.
        final boolean systemInstalled = org.appdevforall.k2go.SystemStateEvaluator.isSystemInstalled(this);

        // ADFA-4919 (2c-ii): marker set + no live installer (both install repos IDLE) means a proot
        // install was killed. Enter recovery instead of quietly lifting the gate to an empty library.
        recovering = !installing
                // ADFA-5143 (plan B): not when the user was brought here to get a system. A killed
                // clone-receive leaves the marker set, so this predicate was true again the moment
                // recovery's own suggestion — Reinstall → Copy from a phone — landed on this screen:
                // dialog, recovery, wizard, clone, dialog. A loop out of the exit.
                //
                // The extra already means "the caller knows there is no usable system and is bringing
                // this person somewhere to fix it", which is exactly when a dialog announcing that the
                // system is broken has nothing to add and everything to block. Leave and come back
                // cold and the marker still puts them in recovery, correctly: they are no longer
                // mid-attempt.
                && !broughtHereToSetUp
                // ADFA-5343 (Phase 5a): recovery is for an INTERRUPTED install (a marker left by a dead
                // process), not a live one. The session token says so directly; the running/owner guards
                // below are now belt-and-suspenders (a live install in this process reads isLive, not
                // isInterrupted) and are kept for the ownerHeld self-heal note.
                && org.appdevforall.k2go.InstallGuard.isInterrupted(this)
                && !InstallProgressRepository.get().current().isRunning()
                && !org.appdevforall.k2go.install.presentation.ModuleQueueRepository.get().isRunning()
                // ADFA-4971: a LIVE deep-env op (backup/restore, clone-receive) legitimately holds
                // InstallGuard. Without this it was mistaken for a killed install → false "reinstall"
                // dialog, and (via the !recovering guard) it blocked the return-to-op routing so a
                // reopen fell to the boot gate instead of the op screen. ownerHeld self-heals after a
                // true kill, so a genuinely interrupted restore still enters recovery.
                && !org.appdevforall.k2go.env.EnvironmentLock.ownerHeld(this);
        android.util.Log.i("K2Go-Recover", "onCreate recovering=" + recovering
                + " interrupted=" + org.appdevforall.k2go.InstallGuard.isInterrupted(this)
                + " systemInstalled=" + systemInstalled
                + " instRunning=" + InstallProgressRepository.get().current().isRunning()
                + " modRunning=" + org.appdevforall.k2go.install.presentation.ModuleQueueRepository.get().isRunning());

        // ADFA-4919 (2c): a proot module install is live (its queue is RUNNING = the service is up).
        // Reopening the app (fresh LibraryActivity, e.g. from the notification) must land on the
        // progress index, not the empty home — open it over the gate; the index drives completion.
        // ADFA-4957 / K2GO-382: a fresh LibraryActivity — from a deep-op notification, or a swipe-away
        // relaunch — must land back on a live op's own screen, not Home/Library (which fights the boot
        // gate and would try to boot the server mid-op). The "which op -> which screen" mapping has one
        // owner now (OpReturnNavigator.forActiveOp), shared with the deep-op notifications so the two
        // cannot drift; the op screens (SetupProgressActivity for a proot queue, BackupJobFragment for a
        // deep-env op) re-bind to the live op from their repositories.
        if (!installing && !recovering) {
            android.content.Intent op = OpReturnNavigator.forActiveOp(this);
            if (op != null) startActivity(op);
        }

        serverController = new ServerController(this, this);
        serverController.start();

        // Keep the gate up while an install runs, showing real progress, and dismiss only
        // when it actually finishes (or fails) — a 2-3 GB download won't beat a timeout.
        InstallProgressRepository.get().state().observe(this, st -> {
            if (st == null || gateDismissed) return;
            if (st.isRunning()) {
                installing = true;
                recovering = false;   // ADFA-4919: a real install is live — not a killed one
                showInstallProgress(st);
            } else if (st.isTerminal()) {
                hideInstallProgress();
                // K2GO-515: was THIS instance the install monitor? (EXTRA_INSTALLING / a live install at
                // open / it saw the install run.) Captured before the reset below; see the CANCELLED branch.
                boolean wasMonitoringInstall = installing;
                installing = false; // install finished; let the server-alive observer lift the gate
                // ADFA-5119: the user gave up on this install. The service has already removed the
                // partial download, the half-written rootfs and the wishlists, and cleared
                // setup_complete — so there is no system for the gate to lift onto. Falling through
                // to the FAILED branch below would land on an empty library, which is the dead end
                // this ticket exists to close. Go back to the decision instead: the tier and the
                // content, chosen again from the start.
                if (st.phase == InstallState.Phase.CANCELLED) {
                    // K2GO-515: CANCELLED is a one-shot "route back to the choice". Consume it (postIdle)
                    // so a stale CANCELLED cannot hijack a later unrelated open (e.g. "Copy from a phone"
                    // opening the Clone tab). Only the install-monitor instance routes back; others just
                    // clear the stale signal. (FAILED already gates on "our install" via InstallGuard.isLive.)
                    InstallProgressRepository.get().postIdle();
                    if (wasMonitoringInstall && !isFinishing()) {
                        startActivity(new android.content.Intent(this, SetupLibraryActivity.class));
                        finish();
                    }
                    return;
                }
                // ADFA-5119: a failure that leaves no system does not open the door. The service
                // keeps the install marker for exactly this case, so the test is the same one the
                // recovery path already uses — and so is the dialog. Its wording ("the setup was
                // stopped before it finished, and the system can't start") is true here without a
                // word changed, and from it the user reaches a restore or a fresh choice.
                //
                // The reason is deliberately NOT appended to the body: it arrives as
                // install_error_download wrapped around Aria2Exit.label(), which is documented as
                // English for logs. Naming the cause on screen needs localized lines per PERMANENT
                // kind, and that belongs with the reworking of this dialog, not here.
                if (st.phase == InstallState.Phase.FAILED
                        && org.appdevforall.k2go.InstallGuard.isLive(this)   // ADFA-5343 (Phase 5a): this process's own install just failed
                        && !gateHeldForRecovery) {   // already shown by the recovery verdict
                    // Latched before the dialog, and checked by onServerReady(): the safety timeout
                    // scheduled at onCreate refuses only while `installing` is true, and the line
                    // above has just set it false. Without this, an install that went live after
                    // onCreate (ADFA-4986) would let that timer open the door behind the dialog.
                    gateHeldForRecovery = true;
                    // ADFA-5119 (review): claim the recovery so the timed verdict cannot repeat it.
                    // The activity is recreated on a dark/light toggle (configChanges has no uiMode);
                    // onCreate re-derives recovering=true from the marker and schedules
                    // evaluateRecovery, then the retained FAILED state reaches the fresh observer and
                    // shows the dialog — and the timer showed a second, stacked, non-cancelable one.
                    recovering = false;
                    showDamagedDialog();
                    return;
                }
                if (st.phase == InstallState.Phase.SUCCESS) {
                    // ADFA-4811: the library is usable on the FIRST run (no relaunch). K2GO-648:
                    // InstallService.finishSuccess() asks for the box; this screen only waits for it.
                    // The gate stays until the server responds (alive observer), with a safety timeout
                    // so the user is never trapped if it doesn't come up.
                    // ADFA-4853: if the wizard banked content, go straight to Finishing setup
                    // (over the library) — no brief stop on the home. That screen shows
                    // "Starting services…" and drains the wishlists when the engine is up.
                    // ADFA-4901 asked for maps here, ADFA-4954 for courses; the list is now kept
                    // in one place, because a type missing from THIS line is a type that is never
                    // drained at all — the screen that would have drained it never opens.
                    if (InstallProgressRepository.get().takeSuccess(st) && PendingContent.anyBanked(this)) {
                        startActivity(new android.content.Intent(this, SetupProgressActivity.class));
                    }
                    new Handler(Looper.getMainLooper()).postDelayed(this::onGateSafetyTimeout,
                            GATE_SAFETY_MS);
                } else {
                    onServerReady(); // FAILED: lift the gate; land on the library (offline)
                    // The run stopped before it changed the library (e.g. the space check refused a
                    // reinstall). Before this, the user only saw the library again, with no reason.
                    // A failure after the wipe keeps the install marker and took the branch above;
                    // a reset or a dashboard rebuild is not an install, and the recovery dialog
                    // (gateHeldForRecovery) already speaks for a damaged system.
                    if (st.phase == InstallState.Phase.FAILED && wasMonitoringInstall
                            && st.op == InstallState.Op.INSTALL && !gateHeldForRecovery) {
                        // Show it once: a dark/light toggle or a rotation recreates the activity
                        // with this intent, and the retained FAILED state would show it again.
                        getIntent().removeExtra(EXTRA_INSTALLING);
                        showInstallRefusedDialog(st.message);
                    }
                }
            }
        });

        // K2GO-648: after the install observer, because the box can be up before this screen opens. The
        // gate lifts here, and that observer does nothing once the gate is gone.
        ServerStateRepository.get().state().observe(this, s -> {
            if (s == null) return;
            if (closing) {
                if (!s.alive) onClosedReady();
            } else if (s.alive && !installing) {
                // ADFA-4811: don't lift the boot gate on a server the installer transiently brings
                // up mid-install; the gate is dismissed when the install reaches a terminal state.
                // ADFA-4919 (2c-ii): if we were in recovery and the server came up, the system boots
                // after all: the marker was stale; clear it and proceed.
                if (recovering) { recovering = false; org.appdevforall.k2go.InstallGuard.end(this); }
                onServerReady();
            }
        });

        // ADFA-5343 (Phase 3): a deep-env op (backup/restore) releases the lock on finishing and sets
        // desired=UP (DeepOpService / CloneFragment); the reconciler observes holder==NONE and boots the
        // box via its one actuator, so Home no longer boots it here. The once-per-op latch (lastDeepOpSeq)
        // and this observer-driven handleServerLaunchClick are gone — the way back has a single owner now.
        // The old guards it carried (not-alive, no owner held, no transition in flight) are subsumed by
        // desired: while the op holds the lock the holder is STOPPED-class so desired is DOWN (no mid-op
        // boot), and the reconciler's actuation is idempotent (no double-launch).

        Handler main = new Handler(Looper.getMainLooper());
        if (installing) {
            // A download is in progress: keep the gate and show live progress; dismissal
            // comes from the install reaching SUCCESS/FAILED, not a timeout.
            showInstallProgress(InstallProgressRepository.get().current());
        } else if (recovering) {
            // ADFA-4919 (2c-ii): keep the gate up while we check a possibly-damaged install. Try to
            // bring the server up (a healthy base just needs starting); after GATE_SAFETY_MS the
            // verdict runs. If the server comes up first, the observer above clears the marker.
            //
            // ADFA-5119: when there is no rootfs on disk, that wait is 25 seconds of a closed gate
            // and nothing else — measured on a force-stop during a paused download. Nothing can
            // start, so the verdict is already known and waiting only delays saying it. Asked of the
            // disk via rootfsPresent(): isSystemInstalled() cannot answer, because the marker that
            // put us in recovery is what makes it false.
            //
            // The same constant already exists one branch below for this exact reasoning: nothing
            // installed, nothing to boot, do not sit there.
            boolean nothingToBoot = !org.appdevforall.k2go.SystemStateEvaluator.rootfsPresent(this);
            if (!nothingToBoot) {
                // ADFA-5343 (Phase 5b): route the recovery boot through desired — the same set-desired
                // power-on gesture Phase 4 uses everywhere. Under the Phase-5a token an interrupted install
                // no longer forces isInstalled=false / Holder.INSTALL, so desired can drive the base up; the
                // reconciler tries (retrying, progress-aware), and the alive-observer above clears the marker
                // and lifts the gate on success. Replaces the deleted handleServerLaunchClick toggle boot.
                org.appdevforall.k2go.env.ServerLifecycleReconciler r =
                        org.appdevforall.k2go.env.ServerLifecycleReconciler.get();
                r.setUserWantsOn(this, true);
                r.requestReconcileNow();   // act now, not on the next tick
                showBootVersion();
            }
            main.postDelayed(this::evaluateRecovery,
                    nothingToBoot ? NO_SYSTEM_GATE_MS : GATE_SAFETY_MS);
        } else if (org.appdevforall.k2go.env.EnvironmentLock.ownerHeld(this)) {
            // ADFA-4960: a deep-env op (clone/backup/restore) holds the lock, so the server is
            // intentionally STOPPED. Don't sit behind the boot gate waiting for a server that won't
            // come up (that was the "reopen during a clone loads forever" bug) — lift it now and show
            // the UI we routed to (e.g. the Clone tab). The op boots the server when it finishes
            // (CloneFragment.releaseCloneEnv / the DeepOp terminal observer), never the boot gate.
            onServerReady();
        } else {
            // ADFA-5343 (Phase 4d-1, corrected): opening the app is a POWER-ON gesture. On a FRESH launch
            // (savedInstanceState == null) of an installed system, set desired=UP so the reconciler boots
            // the box — "open = boot". This is set-desired, not the old raw autostart: it is idempotent,
            // and gated to a fresh launch so a config-change recreate (rotation) does not re-power-on.
            // The desired-gate ("stay off") then applies ONLY to a background PROCESS-RESTART after a
            // turn-off — no Activity, so no power-on gesture, so userWantsOn stays false and the box stays
            // down (the real D3 case). Settings turn-off = setUserWantsOn(false) = stop + no background.
            if (systemInstalled && savedInstanceState == null) {
                org.appdevforall.k2go.env.ServerLifecycleReconciler.get().setUserWantsOn(this, true);
                showBootVersion();
                // K2GO-559: privacy changes left for "Later" (or the one-time off) apply at app open.
                org.appdevforall.k2go.privacy.presentation.PendingRestartsOnOpen.run(this);
            }
            // Safety: never trap the user behind the gate — but ADFA-4986: don't lift it mid-install.
            // Deliberate trade-off: while an install is live there is intentionally NO safety-timeout
            // dismissal here; the gate is lifted only when the install reaches a terminal state (the
            // InstallProgressRepository observer: SUCCESS waits for the server then opens, FAILED opens
            // to the offline library) — the same contract as the first-run `if (installing)` branch,
            // which also has no safety net. A genuinely hung install (no terminal) is a separate
            // concern owned by the installer, not something to paper over by opening a broken system.
            main.postDelayed(this::onGateSafetyTimeout,
                    systemInstalled ? GATE_SAFETY_MS : NO_SYSTEM_GATE_MS);
        }
    }

    /** ADFA-4910: locale-aware "NN%" (explicit Locale so digits localize and lint is happy). */
    private static String pct(int p) {
        return String.format(java.util.Locale.getDefault(), "%d%%", p);
    }

    private void showInstallProgress(InstallState st) {
        if (installProgress == null || st == null || !st.isRunning()) return;
        stopBootEllipsis();   // ADFA-4837: an install owns the status line; stop the boot animation
        if (bootVersion != null) bootVersion.setVisibility(View.GONE);
        installProgress.setVisibility(View.VISIBLE);
        if (installBar != null) installBar.setVisibility(View.VISIBLE);   // ADFA-4837: boot/shutdown hide it
        // ADFA-5119: the figure rows RESERVE their line instead of collapsing it. Only one of the two
        // is ever filled, but a GONE row shortened the panel — and the panel's height is what places
        // the animation above it, so every phase change nudged the whole screen. INVISIBLE keeps the
        // line, so the status text, the bar, the figures and the shopfront all hold their positions
        // from the first byte to the last. Same complaint ADFA-4910 and ADFA-5118 fixed for the
        // percentage, one level up: nothing should dance.
        // Exactly ONE of the two is laid out at any moment — the other is GONE — so the panel always
        // has one figure line and never one or two. INVISIBLE rather than GONE for the default,
        // because a collapsed row shortened the panel, and the panel's height is what places the
        // animation above it: every phase change was nudging the whole screen. Reserving the line
        // holds the status text, the bar, the figures and the shopfront still from the first byte to
        // the last — the complaint ADFA-4910 and ADFA-5118 already answered for the percentage.
        if (installPercentRow != null) installPercentRow.setVisibility(View.INVISIBLE);
        if (downloadRow != null) downloadRow.setVisibility(View.GONE);   // ADFA-4895
        renderDownloadActions(st);   // ADFA-5119
        // Re-arm the presence latch whenever the download is not held: the next hold is a new window
        // and deserves to be told again.
        if (!st.isSoftFailed()) userPresenceSent = false;
        if (st.isHeld()) {
            // ADFA-5119: stopped, and it has to look stopped. The status line says so instead of
            // "Downloading your library…", which would be a lie while nothing moves, and the bar
            // keeps its position because the bytes are still on disk — a bar that dropped to zero
            // would suggest the transfer was lost. Rate and estimate are gone: with nothing moving
            // there is no rate to report, and an estimate would be a guess about when the user will
            // press the button. That leaves one figure, so it takes the two-column row.
            //
            // Both held states render the same way; only the line differs. A pause needs no
            // explanation because the user did it, and a stop needs one because they did not — so
            // SOFTFAILED brings its own already-localized reason and PAUSED reads its label here.
            installStatus.setText(st.isSoftFailed() && !st.message.isEmpty()
                    ? st.message : getString(R.string.k2go_dl_paused));
            installBar.setIndeterminate(false);
            installBar.setProgress(st.percent);
            if (installPercentRow != null) {
                installPercentRow.setVisibility(View.VISIBLE);
                installPercent.setText(pct(st.percent));
                installPercent.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
                installEta.setText("");
                installEta.setVisibility(View.GONE);
            }
            installDetail.setText("");
        } else if (st.phase == InstallState.Phase.DOWNLOADING) {
            // ADFA-5119: while a retry is in flight the note owns this line. Every attempt restarts
            // from the IPv4/IPv6 probe, so without it the same three probes scroll past a second and
            // a third time with nothing to say which time this is — and the count is precisely what
            // tells the user whether waiting is still worth it.
            // K2GO-448: the rootfs install is two measured bars (download, then verify+extract);
            // mark this one as stage 1 of 2 so the per-stage time does not read as a slowdown.
            installStatus.setText(org.appdevforall.k2go.deploy.domain.ExtractProgress.stepped(0, ROOTFS_INSTALL_STAGES,
                    st.message.isEmpty()
                            ? getString(R.string.k2go_downloading_library) : st.message));
            installBar.setIndeterminate(false);
            installBar.setProgress(st.percent);
            // ADFA-4895: one table per line, sized to the line, rather than one table stretched
            // over both. Before the transfer starts the line carries two things — "0%" and
            // "Test IPv4" — and pushing those through a three-column row leaves a visible hole
            // where the third would be. Once a rate and an estimate are both real there are three,
            // and they get a row built for three. Either way every figure sits in a fixed column,
            // so a rate swinging between "412KiB/s" and "37MiB/s" cannot drag the % sideways —
            // the dance ADFA-4910 and ADFA-5118 already fixed for extract.
            boolean threeUp = !st.speed.isEmpty() && !st.eta.isEmpty();
            if (threeUp && downloadRow != null) {
                // The three-column row replaces the two-column one rather than joining it: one line
                // either way, so the handover does not change the panel's height.
                if (installPercentRow != null) installPercentRow.setVisibility(View.GONE);
                downloadRow.setVisibility(View.VISIBLE);
                dlPercent.setText(pct(st.percent));
                dlRate.setText(st.speed);
                dlEta.setText("·  " + st.eta);
            } else if (installPercentRow != null) {
                installPercentRow.setVisibility(View.VISIBLE);
                installPercent.setText(pct(st.percent));
                boolean hasSecond = !st.speed.isEmpty();
                installEta.setText(hasSecond ? st.speed : "");
                installEta.setVisibility(hasSecond ? View.VISIBLE : View.GONE);
                // Alone, the % owns the row and centres — the rule ADFA-5118 already applies
                // before its own estimate appears.
                installPercent.setGravity(hasSecond
                        ? android.view.Gravity.END : android.view.Gravity.CENTER_HORIZONTAL);
            }
            installDetail.setText("");
        } else if (st.phase == InstallState.Phase.VERIFYING || st.phase == InstallState.Phase.EXTRACTING) {
            // ADFA-5118: the unified verify+extract bar. Both passes render identically — determinate
            // bar + % + ETA + current file — so there is no "first nothing, then detail" asymmetry.
            // Only the verb on the status line changes at the handoff.
            boolean verifying = st.phase == InstallState.Phase.VERIFYING;
            // K2GO-448: stage 2 of 2 (verify and extract share one unified bar; only the verb changes).
            installStatus.setText(org.appdevforall.k2go.deploy.domain.ExtractProgress.stepped(1, ROOTFS_INSTALL_STAGES,
                    org.appdevforall.k2go.deploy.domain.ExtractProgress.firstLine(
                            getString(verifying ? R.string.k2go_verifying_files : R.string.install_status_extracting))));
            if (st.percent < 0) {
                // Indeterminate fallback: before the first byte lands, or an archive whose size we
                // couldn't read (no byte-based %). Animated hint on the DETAIL line (where the % goes).
                installBar.setIndeterminate(true);
                startReadingEllipsis(getString(R.string.k2go_reading));
            } else {
                // Determinate — real % plus the current file's basename (no path, no counter): one
                // ellipsized line that never overlaps.
                installBar.setIndeterminate(false);
                installBar.setProgress(st.percent);
                // ADFA-4910: the % lives on its own fixed line (always the same spot); the file
                // name gets the line below, so it can grow/shrink without moving the number.
                // ADFA-5118: % and ETA sit in two weighted columns — the ETA (st.speed) can change
                // width without shoving the %, so the number stays put across "3 min"->"almost done".
                if (installPercentRow != null) {
                    installPercentRow.setVisibility(View.VISIBLE);
                    installPercent.setText(pct(st.percent));
                    // ADFA-5118: with no ETA yet (verify, or extract before a rate is known) the %
                    // owns the whole row — centre it (there is space to spare). Once the ETA appears
                    // (past the 50% handoff) hide-nothing: the % slides to the ~40% pivot and the ETA
                    // fills to its right, so the pair reads balanced. Hiding the ETA cell (GONE) lets
                    // the weighted % cell take the full width to centre against.
                    boolean hasEta = !st.speed.isEmpty();
                    installEta.setText(hasEta ? "·  " + st.speed : "");
                    installEta.setVisibility(hasEta ? View.VISIBLE : View.GONE);
                    installPercent.setGravity(hasEta
                            ? android.view.Gravity.END : android.view.Gravity.CENTER_HORIZONTAL);
                }
                installDetail.setText(org.appdevforall.k2go.deploy.domain.ExtractProgress.fileLabel(st.message));
            }
        } else {
            installStatus.setText(st.message.isEmpty() ? getString(R.string.k2go_setting_up_library) : st.message);
            installBar.setIndeterminate(true);
            installDetail.setText("");
        }
    }

    private void hideInstallProgress() {
        stopBootEllipsis();   // ADFA-4837
        if (installProgress != null) installProgress.setVisibility(View.GONE);
        if (bootVersion != null) bootVersion.setVisibility(View.GONE);   // the shutdown screen shows it again
        if (dlActions != null) dlActions.setVisibility(View.GONE);   // ADFA-5119
        // ADFA-5119: the lift is NOT undone here, deliberately. This runs the instant the install
        // reaches a terminal, and the very next thing is the gate's OPEN flip — so dropping the
        // animation back down first made it jump once more, on the last frame the user sees. Once an
        // install has raised it, it stays raised for the life of this Activity; after the flip the
        // view is GONE and the value stops mattering. A launch with no install never raises it at
        // all, which is why the ordinary boot still uses the full screen.
    }

    /**
     * ADFA-5119: which of the labels is true right now, and whether the pair is offered at all.
     *
     * <p>Only a transfer can be paused or abandoned. Verify, extract and provisioning are not
     * offered the controls at all — there is no safe point to stop an extract, and a rootfs left
     * half-written is exactly the unnameable state this ticket exists to remove.
     */
    private void renderDownloadActions(InstallState st) {
        if (dlActions == null) return;
        // ADFA-5119: the buttons RESERVE their row for the whole install, whether or not they are
        // offered. Verify, extract and provisioning have no control to give, but collapsing the row
        // there made the panel two rows shorter and dropped the animation by that much at every
        // handover — a jolt in the middle of an operation whose whole point is that it looks steady.
        // The space costs nothing: it is the bottom of a screen with nothing else on it.
        boolean offered = st.phase == InstallState.Phase.DOWNLOADING || st.isHeld();
        dlActions.setVisibility(offered ? View.VISIBLE : View.INVISIBLE);
        liftGateForActions(true);
        if (!offered) return;
        // One button, three labels, and the state picks which one is true. Retry and Resume run the
        // same code — aria2 continues from its control file either way — so the label is the only
        // thing that distinguishes "you stopped this" from "something stopped this".
        dlToggle.setText(st.isSoftFailed() ? R.string.k2go_dl_retry
                : st.isPaused() ? R.string.k2go_dl_resume : R.string.k2go_dl_pause);
        // K2GO-385: the toggle is the FILLED primary in every state (Pause / Resume / Retry), matching
        // the FQR download card and the download-card design ladder (k2go-library-download-sizes-v1:
        // "primary = filled, secondary = text in clay"). The colour lives entirely in the filled boot
        // style (Widget.K2Go.Button.OnBootPaper, fixed k2go_boot_accent teal so it does not flip pale at
        // night on this fixed paper), so no per-state tint is set in code -- only the label changes.
        //
        // This intentionally REMOVES the ADFA-5119 emphasis rule (Pause / Resume stayed outlined and
        // only Retry took the filled treatment). K2GO-385 homogenizes the two download surfaces (library
        // and FQR) onto one ladder, so the primary action is filled in every state. Homogenization of the
        // content wins over the earlier per-state emphasis; that ADFA-5119 behavior is deliberately gone.
        // Both controls, always. A first pass hid Pause during the IPv4/IPv6 probe on the assumption
        // that the probe carries no rate — the device showed otherwise: it reports "Test IPv6" in
        // the rate slot, so the guard never fired. Dropped rather than repaired, because what it was
        // protecting against turns out to be acceptable. `stopRequest` is latched and cleared per
        // run (Aria2Manager:125), so a pause tapped during the probe applies to the transfer that
        // follows and lands at 0% instead of doing nothing. Distinguishing the probe honestly would
        // mean carrying a "not transferring yet" marker in the state, which is more model for a
        // button that already behaves.
        dlToggle.setVisibility(View.VISIBLE);
    }

    /**
     * ADFA-5119: make room under the animation for the panel that covers it.
     *
     * <p>Padding on the animation rather than a margin on the panel, because the Lottie is
     * {@code fitCenter}: padding is the box it fits inside, so the drawing re-centres instead of
     * being clipped. Set from here rather than in XML so a normal boot — no install, no panel —
     * still uses the full height.
     *
     * <p><b>The figure is the panel's own height, not a constant.</b> A first pass used 56dp and on
     * a device nothing moved, which is arithmetic rather than bad luck: fitCenter centres inside
     * {@code height - padding}, so the drawing's centre sits at {@code (H - P) / 2}. To centre it in
     * the space above a panel of height {@code A}, P has to equal A — and the panel is well over
     * 200dp with the status line, the bar, the figures, the detail and now two buttons. Measuring it
     * also means the animation follows the panel when a row appears or goes.
     */
    private void liftGateForActions(boolean lifted) {
        if (bootGate == null) return;
        if (lifted && installProgress != null && installProgress.getHeight() == 0) {
            // Asked before the panel has been laid out (the first render happens in onCreate). Come
            // back once it has a height to report — but re-derive `lifted` from the panel rather than
            // passing true again: if a terminal arrives in between, hideInstallProgress() makes it
            // GONE, its height stays 0, and a runnable that reposted itself unconditionally would
            // repost forever and hold the Activity through the view.
            installProgress.post(() -> {
                if (installProgress == null || isFinishing()) return;
                liftGateForActions(installProgress.getVisibility() == View.VISIBLE);
            });
            return;
        }
        int pad = (lifted && installProgress != null) ? installProgress.getHeight() : 0;
        if (bootGate.getPaddingBottom() != pad) {
            bootGate.setPadding(bootGate.getPaddingLeft(), bootGate.getPaddingTop(),
                    bootGate.getPaddingRight(), pad);
        }
    }

    /**
     * ADFA-5119: tell the service somebody is here, once, while the download is held.
     *
     * <p>A held download fails through to recovery after a minute so an unattended install cannot sit
     * there until morning. That protection is wrong the moment there is a person in front of it, and
     * a touch is the only honest evidence of one — so the first touch drops the clock and the state
     * then waits as long as they need.
     *
     * <p>Latched, because this fires on every touch event and the service only needs telling once.
     * Reset when the phase leaves the held state, in {@link #showInstallProgress}.
     */
    /**
     * ADFA-5119 (review): presence expires when the screen does.
     *
     * <p>The first touch drops the held window; without this, that drop was permanent — touch once,
     * walk away, and the install waits forever with nobody to answer it. Leaving is the honest end of
     * "somebody is here", so it hands the clock back.
     */
    @Override
    protected void onStop() {
        super.onStop();
        if (userPresenceSent && InstallProgressRepository.get().current().isSoftFailed()) {
            userPresenceSent = false;
            sendToInstallService(
                    org.appdevforall.k2go.install.presentation.InstallService.ACTION_USER_ABSENT);
        }
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        if (userPresenceSent) return;
        if (!InstallProgressRepository.get().current().isSoftFailed()) return;
        userPresenceSent = true;
        sendToInstallService(org.appdevforall.k2go.install.presentation.InstallService.ACTION_USER_PRESENT);
    }

    /** ADFA-5119: Pause and Resume are the same button, so they are the same tap. */
    private void onDownloadToggle() {
        InstallState st = InstallProgressRepository.get().current();
        if (st.isHeld()) {
            sendToInstallService(org.appdevforall.k2go.install.presentation.InstallService.ACTION_RESUME);
        } else if (st.phase == InstallState.Phase.DOWNLOADING) {
            sendToInstallService(org.appdevforall.k2go.install.presentation.InstallService.ACTION_PAUSE);
        }
    }

    /**
     * ADFA-5119: Cancel asks first, because it is not the loud twin of Pause.
     *
     * <p>Pause keeps the bytes and the decision behind them; Cancel gives up both — the transfer
     * starts over from nothing and the tier and content are chosen again. The body names both
     * losses. It does not repeat the percentage: that figure is on screen behind this dialog, and a
     * second copy of it here would be a second place formatting the same fact.
     */
    private void confirmCancelDownload() {
        // K2GO-385: cancel-the-download confirm -> the shared BrandDialog (destructive: it stops + starts over).
        new org.appdevforall.k2go.ui.dialog.BrandDialog(this)
                .setTitle(R.string.k2go_dl_cancel_title)
                .setMessage(R.string.k2go_dl_cancel_body)
                .setDestructive(R.string.k2go_dl_cancel_confirm, () ->
                        sendToInstallService(
                                org.appdevforall.k2go.install.presentation.InstallService.ACTION_CANCEL))
                .setNegative(R.string.k2go_dl_cancel_keep, null)
                .show();
    }

    /**
     * ADFA-5119: plain {@code startService}, deliberately, not {@code startForegroundService}.
     *
     * <p>These actions are only ever offered while the service is demonstrably alive — it is the
     * thing that posted the DOWNLOADING or PAUSED state being rendered. Their branches answer
     * without calling {@code startForeground}, so promoting the start would leave Android waiting
     * for a foreground notification that never comes if the service had already gone away:
     * ForegroundServiceDidNotStartInTimeException, on a stale button tap. The same reasoning is
     * written out at {@code ContentStateInvalidator.replacementStarting}.
     */
    private void sendToInstallService(String action) {
        try {
            startService(new Intent(this,
                    org.appdevforall.k2go.install.presentation.InstallService.class).setAction(action));
        } catch (Exception e) {
            Log.w(TAG, "could not deliver " + action + " to the install service", e);
        }
    }

    /**
     * The boot gate is a fixed light "paper" Lottie shown in both themes, so under edge-to-edge its
     * white surface sits behind the transparent status bar. While the gate owns the screen, force
     * dark status-bar icons regardless of theme (else dark theme's light icons vanish on the white
     * paper); when it lifts, restore the theme default (values[-night]/bools.xml drives the normal
     * UI). The navigation bar is left to the theme (windowLightNavigationBar unset), unchanged here.
     */
    private void setGateStatusBar(boolean gateShown) {
        androidx.core.view.WindowInsetsControllerCompat c = androidx.core.view.WindowCompat
                .getInsetsController(getWindow(), getWindow().getDecorView());
        boolean lightStatusBar = gateShown || getResources().getBoolean(R.bool.k2go_light_system_bars);
        c.setAppearanceLightStatusBars(lightStatusBar);
    }

    /**
     * K2GO-553: the gate safety timeout. A boot that prepares the system takes longer than
     * {@link #GATE_SAFETY_MS}, so while the preparing screen holds, wait more (it caps the hold).
     */
    private void onGateSafetyTimeout() {
        if (gateDismissed || installing) return;
        long hold = preparing != null ? preparing.holdRemainingMs() : 0L;
        if (hold > 0L) {
            new Handler(Looper.getMainLooper()).postDelayed(this::onGateSafetyTimeout,
                    Math.min(hold, GATE_SAFETY_MS));
            return;
        }
        onServerReady();
    }

    private void onServerReady() {
        if (gateDismissed || bootGate == null) {
            return;
        }
        // ADFA-5119: a failed build left no system, and the user has a blocking choice on screen.
        // Every caller of this method — the alive observer, both safety timeouts, the recovery
        // verdict — means "it is safe to show the library now", and here it is not: there is nothing
        // behind the gate. One latch, checked at the single place the gate opens, rather than the
        // same condition repeated at four call sites.
        if (gateHeldForRecovery) {
            return;
        }
        gateDismissed = true;
        setGateStatusBar(false);   // gate is lifting; return the status-bar icons to the theme default
        hideInstallProgress();
        maybeAutoCheckUpdate();   // ADFA-4984: gate is open now — safe to run the one-per-launch check
        // ADFA-4932: mount the feedback FAB only once the library is usable: never over the boot gate
        // or the install progress.
        placeFeedbackFab();
        if (reduceMotion()) { bootGate.setVisibility(View.GONE); askOnlineChoiceThenAuthNotice(); return; }
        bootGate.removeAllAnimatorListeners();
        bootGate.setRepeatCount(0);
        bootGate.setMinAndMaxFrame("B_OPEN_FLIP");
        bootGate.addAnimatorListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (bootGate != null) {
                    bootGate.setVisibility(View.GONE);
                }
                askOnlineChoiceThenAuthNotice();   // K2GO-552/588: after the gate is gone
            }
        });
        bootGate.playAnimation();
    }

    private void showTab(int itemId) {
        final String title;
        if (itemId == R.id.nav_connect) {
            title = "Connect";
        } else if (itemId == R.id.nav_clone) {
            title = "Clone";
        } else if (itemId == R.id.nav_settings) {
            title = "Settings";
        } else {
            title = "Library";
        }
        androidx.fragment.app.Fragment f;
        if (itemId == R.id.nav_library) {
            f = new LibraryHomeFragment();
        } else if (itemId == R.id.nav_connect) {
            f = new ConnectFragment();
        } else if (itemId == R.id.nav_clone) {
            f = new CloneFragment();
        } else if (itemId == R.id.nav_settings) {
            f = new SettingsFragment();
        } else {
            f = PlaceholderFragment.newInstance(title);
        }
        // Switching tabs clears any Settings sub-screen on the back stack.
        getSupportFragmentManager().popBackStack(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE);
        getSupportFragmentManager().beginTransaction()
                .replace(R.id.k2go_nav_host, f)
                .commit();
    }

    /** Show the rail in medium/expanded (>= 600dp wide), the bottom bar in compact. */
    private void applyNavForWidth() {
        boolean wide = getResources().getConfiguration().screenWidthDp >= MEDIUM_MIN_DP;
        if (railNav != null) railNav.setVisibility(wide ? View.VISIBLE : View.GONE);
        if (bottomNav != null) bottomNav.setVisibility(wide ? View.GONE : View.VISIBLE);
    }

    /**
     * Puts the feedback button above the "Get more" and "Manage" row (72dp, plus a 16dp gap). The space
     * under the content is measured after layout: the tab bar when it shows, plus the navigation bar
     * inset on Android 15+.
     */
    private void placeFeedbackFab() {
        View column = findViewById(R.id.k2go_content_column);
        View host = findViewById(R.id.k2go_nav_host);
        host.post(() -> {
            int belowPx = Math.max(0, column.getHeight() - host.getBottom());
            int belowDp = Math.round(belowPx / getResources().getDisplayMetrics().density);
            org.appdevforall.k2go.feedback.presentation.FeedbackFab.installOn(this, "library", belowDp + 88);
        });
    }

    /** Keep both nav widgets on the same selected tab without re-triggering the listener. */
    private void syncSelection(int id) {
        navSyncing = true;
        if (bottomNav != null && bottomNav.getSelectedItemId() != id) bottomNav.setSelectedItemId(id);
        if (railNav != null && railNav.getSelectedItemId() != id) railNav.setSelectedItemId(id);
        navSyncing = false;
    }

    /** K2GO-641: bring the Library tab to the front. One owner of the hotspot checklist's exit, so the
     *  three share screens do not each re-implement the navigation (CLEAR_TOP reuses this instance;
     *  onNewIntent honours EXTRA_TAB). */
    public static void openLibraryTab(android.content.Context ctx) {
        ctx.startActivity(new android.content.Intent(ctx, LibraryActivity.class)
                .putExtra(EXTRA_TAB, R.id.nav_library)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // configChanges keeps the activity alive (no boot-gate replay); just re-pick the nav.
        applyNavForWidth();
        if (gateDismissed) placeFeedbackFab();
        syncSelection(currentTab);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(STATE_TAB, currentTab);
    }

    /** Push a Settings sub-screen (Language/About/Advanced/Feedback) keeping the bottom nav. */
    public void openSettingsSub(androidx.fragment.app.Fragment f) {
        getSupportFragmentManager().beginTransaction()
                .replace(R.id.k2go_nav_host, f)
                .addToBackStack("settings_sub")
                .commit();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // ADFA-4842: an install finished and CLEAR_TOP'd back here (reused instance). Honor EXTRA_TAB so
        // we land on the Library (Home) tab, not whatever tab was showing when the user left — e.g. they
        // opened Module management from Settings, so without this they'd land back on Settings.
        if (intent != null) {
            int tab = intent.getIntExtra(EXTRA_TAB, -1);
            if (tab != -1) { currentTab = tab; showTab(tab); syncSelection(tab); }
        }
        // ADFA-4842: Home is a MONITOR, not an actuator — it does NOT start the server here. The server
        // is started by the actuators: app launch (onCreate boot flow) and the install index at the end
        // of a module batch. Home only observes ServerStateRepository and reflects it.
    }

    private static final java.util.regex.Pattern PDSM_SVC = java.util.regex.Pattern.compile("\\[pdsm:([^\\]]+)\\]");

    /** Viewer of the pdsm output: each "[pdsm:<service>] ..." line names the service on the boot or shutdown screen. */
    private final org.appdevforall.k2go.env.EnvironmentProgress.LineListener pdsmLines = line -> {
        if (preparing != null) preparing.onLine(line);   // K2GO-553
        java.util.regex.Matcher m = PDSM_SVC.matcher(line);
        if (m.find()) {
            final String svc = m.group(1);
            runOnUiThread(() -> {
                if (closing) showShutdownService(svc);
                else showBootService(svc);
            });
        }
    };

    /** ADFA-4834: the service currently stopping, under "Shutting down...". */
    private void showShutdownService(String service) {
        if (installDetail != null) installDetail.setText(service);
    }

    @Override
    protected void onResume() {
        super.onResume();
        org.appdevforall.k2go.env.EnvironmentProgress.setLineListener(pdsmLines);
        if (preparing != null) preparing.onResumed();   // K2GO-553: the reconciler may boot during the splash
        if (serverController != null) serverController.onResume();
        if (updateController != null) updateController.registerDownloadReceiver();
        maybeAutoCheckUpdate();   // ADFA-4984: deferred until the boot gate has opened
        askOnlineChoiceThenAuthNotice();   // K2GO-588, K2GO-552
        maybeStartDiskGuardReport();   // K2GO-391
    }

    /**
     * K2GO-391 / ADR-386 section 12: the disk guard runs in a background service and cannot launch the
     * feedback email itself, so its notification opens this activity carrying a pre-filled report. Hand it
     * to the existing feedback flow here (onResume covers both a fresh start and a tap onto the running
     * app). Consume the extra so a later resume -- rotation, returning from another screen -- never
     * re-fires it. Posted so the screenshot capture runs after the view is laid out.
     */
    private void maybeStartDiskGuardReport() {
        Intent i = getIntent();
        if (i == null) return;
        String msg = i.getStringExtra(EXTRA_DISK_GUARD_REPORT);
        if (msg == null || msg.isEmpty()) return;
        i.removeExtra(EXTRA_DISK_GUARD_REPORT);
        setIntent(i);
        getWindow().getDecorView().post(() ->
                org.appdevforall.k2go.feedback.presentation.FeedbackFab.sendFeedback(
                        this, "disk-guard",
                        org.appdevforall.k2go.feedback.domain.FeedbackType.BUG, msg));
    }

    @Override
    protected void onPause() {
        super.onPause();
        org.appdevforall.k2go.env.EnvironmentProgress.clearLineListener(pdsmLines);
        if (serverController != null) serverController.onPause();
        if (updateController != null) updateController.unregisterDownloadReceiver();
    }

    /** K2GO-588: an install from before the one privacy choice is asked once, after the boot gate
     *  and never during a first install (the wizard asks then). Until the answer: Keep offline.
     *  Called when the gate opens (cold start) and from onResume (the gate was already open). */
    private void maybeAskOnlineChoice(Runnable after) {
        if (onlineChoiceAsking || installing || !gateDismissed
                || org.appdevforall.k2go.delivery.data.OnlineConsent.wasAsked(this)) {
            if (!onlineChoiceAsking) after.run();
            return;
        }
        onlineChoiceAsking = true;
        org.appdevforall.k2go.delivery.presentation.OnlineChoiceDialog.askOnce(this, () -> {
            onlineChoiceAsking = false;
            maybeAutoCheckUpdate();
            after.run();
        });
    }

    /** The gate is gone: first the one-time privacy question, then the admin-password notice, so
     *  the two dialogs never stack. */
    private void askOnlineChoiceThenAuthNotice() {
        maybeAskOnlineChoice(this::maybeCheckAuthNotice);
    }

    /** ADFA-4984: exposed so Settings -> About can trigger a manual "Check for updates". */
    public org.appdevforall.k2go.update.presentation.UpdateController updateController() {
        return updateController;
    }

    /** ADFA-4984: one silent OTA check per launch, but only once the boot gate has opened (so an
     *  "update available" dialog never lands over the gate) and never during a first install. Called
     *  from onResume and from onServerReady, whichever settles last; guarded to run at most once. */
    private void maybeAutoCheckUpdate() {
        if (updateController == null || otaAutoChecked || installing || !gateDismissed) return;
        // K2GO-580: the silent check follows allowsAutomatic; a later onResume tries again, since
        // otaAutoChecked stays false.
        if (!org.appdevforall.k2go.networkpolicy.data.NetworkCostAdmission.allowsAutomatic(this)) return;
        otaAutoChecked = true;
        updateController.checkForUpdates(false);
    }

    /** K2GO-552: once per launch, after the gate opened AND its open animation ended (the gate view is
     *  gone, so the notice is the first thing over Home), never during a first install (same rule as
     *  the OTA check), and only when Home says "Ready" (the services answered): warn about a broken
     *  auto-login or a factory admin password. Home calls it when its header turns "Ready". */
    void maybeCheckAuthNotice() {
        if (maybeShowSecureResult()) return;   // never two dialogs; the notice comes at the next call
        if (authNoticeChecked || installing || !gateDismissed) return;
        if (bootGate != null && bootGate.getVisibility() != View.GONE) return;
        androidx.fragment.app.Fragment f = getSupportFragmentManager().findFragmentById(R.id.k2go_nav_host);
        if (!(f instanceof LibraryHomeFragment) || !((LibraryHomeFragment) f).isReady()) return;
        // K2GO-671: a fresh box gets its random passwords from FreshBoxPasswords, with no screen. Home
        // shows only its result; while the job runs, no reminder (the passwords are about to change).
        final org.appdevforall.k2go.auth.data.FreshBoxPasswords fresh =
                org.appdevforall.k2go.auth.data.FreshBoxPasswords.of(this);
        final org.appdevforall.k2go.auth.data.FreshBoxPasswords.Snapshot snap = fresh.state().getValue();
        if (snap != null && snap.outcome != null) {
            authNoticeChecked = true;
            org.appdevforall.k2go.auth.presentation.AuthNoticeController.showFreshBoxResult(
                    this, snap.outcome, this::openAuthentication);
            fresh.resultShown();
            return;
        }
        if (snap != null && snap.due) return;   // the state observer calls again when the job ends
        authNoticeChecked = true;
        org.appdevforall.k2go.auth.presentation.AuthNoticeController.check(this, this::openAuthentication);
    }

    /** K2GO-658: a password request waited for a dashboard update: when the wait ends, say what happened. */
    private void observeSecurePasswords() {
        final org.appdevforall.k2go.auth.data.SecurePasswordsRequests requests =
                org.appdevforall.k2go.auth.data.SecurePasswordsRequests.of(this);
        requests.finished().observe(this, f -> maybeShowSecureResult());
        // K2GO-671: the fresh-box job ended or has a result: Home may speak now (its own rules decide).
        org.appdevforall.k2go.auth.data.FreshBoxPasswords.of(this).state().observe(this, s -> maybeCheckAuthNotice());
    }

    /** The result waits while the boot gate is in front; the next call after the gate shows it.
     *  Returns true when it showed something. */
    private boolean maybeShowSecureResult() {
        final org.appdevforall.k2go.auth.data.SecurePasswordsRequests requests =
                org.appdevforall.k2go.auth.data.SecurePasswordsRequests.of(this);
        final org.appdevforall.k2go.auth.domain.SecurePasswordsFlow.Finished f = requests.finished().getValue();
        if (f == null || !gateDismissed || (bootGate != null && bootGate.getVisibility() != View.GONE)) return false;
        requests.consumeFinished();
        org.appdevforall.k2go.auth.presentation.AuthNoticeController.showFinished(this, f, this::openAuthentication);
        return true;
    }

    private void openAuthentication() {
        currentTab = R.id.nav_settings;
        showTab(currentTab);
        syncSelection(currentTab);
        openSettingsSub(SettingsSubFragment.newInstance("authentication"));
    }

    @Override
    protected void onDestroy() {
        // ADFA-4947: stop the ellipsis animators so their self-reposting Runnable can't outlive the
        // Activity (the Handler would otherwise keep a reference to this screen via the TextViews).
        if (bootEllipsis != null) bootEllipsis.stop();
        if (readingEllipsis != null) readingEllipsis.stop();
        if (preparing != null) preparing.release();
        super.onDestroy();
    }

    /** ADFA-4919 (2c-ii): after the recovery timeout, decide whether a killed proot install left the
     *  system usable (stale marker -> proceed) or damaged (-> tell the user to reinstall). */
    private void evaluateRecovery() {
        if (isFinishing() || gateDismissed || !recovering) return;   // observer/terminal may have cleared it
        recovering = false;
        boolean interrupted = org.appdevforall.k2go.InstallGuard.isInterrupted(this);
        boolean reachable = ServerStateRepository.get().current().alive;
        org.appdevforall.k2go.install.domain.InterruptedInstallDetector.Verdict v =
                org.appdevforall.k2go.install.domain.InterruptedInstallDetector.evaluate(interrupted, reachable);
        android.util.Log.i("K2Go-Recover", "verdict=" + v + " interrupted=" + interrupted + " reachable=" + reachable);
        if (v == org.appdevforall.k2go.install.domain.InterruptedInstallDetector.Verdict.DAMAGED_REINSTALL) {
            // ADFA-5119 (review): the guard was one-directional. The observer's branch latched
            // `recovering` before showing the dialog, but this path set neither latch — so a FAILED
            // post arriving afterwards stacked a second non-cancelable dialog, and with
            // gateHeldForRecovery unset a server coming up could open the gate behind it.
            gateHeldForRecovery = true;
            // ADFA-5343 (Phase 5a): the base is genuinely damaged (interrupted install, never came up).
            // Cut desired=DOWN so the reconciler stops re-trying pdsm start on a rootfs that won't boot —
            // an intent, not a new state. It persists (WatchdogEnable), so a background relaunch does not
            // re-open the retry loop; the recover/reinstall route below owns the fix. On a successful
            // Recover the box comes back on via desired again (open = boot), so the cut is not "off too far".
            org.appdevforall.k2go.env.ServerLifecycleReconciler.get().setUserWantsOn(this, false);
            showDamagedDialog();
        } else {
            if (interrupted) org.appdevforall.k2go.InstallGuard.end(this);   // stale marker — system is usable
            onServerReady();
        }
    }

    /** ADFA-4919 (2c-ii) / ADFA-5023: a proot install was killed and the system can't start. Instead of
     *  the old dead-end (only "Close" -> finishAffinity, which dumped the user out of the app), offer an
     *  in-app recovery: open Backup & restore, where they can restore a backup OR reinstall from scratch.
     *  Both paths work without a healthy rootfs. Blocking, non-cancelable; "Close" still exits. */
    private void showDamagedDialog() {
        if (isFinishing()) return;
        // K2GO-385: the interrupted/damaged error uses the shared BrandDialog, like the other confirms
        // (design k2go-install-interrupted-dialog). A clay error icon carries the state (the title stays
        // ink); Recover is the filled primary; Close the text secondary; "Report the problem" a quiet
        // muted tertiary. Non-cancelable: the user must pick recover or close.
        //
        // ADFA-5119: report it from here, where the user is standing when it matters. The app knows what
        // happened and they do not, so the description is filled from the install log. The screenshot the
        // report captures is this dialog, which is the right picture (routing is ADFA-5130's: email keeps
        // the attachment, Slack gets the text). setDismissOnNeutral(false) keeps the dialog up so the two
        // real choices -- recover, or close -- are still there after reporting.
        org.appdevforall.k2go.ui.dialog.BrandDialog d = new org.appdevforall.k2go.ui.dialog.BrandDialog(this)
                .setIcon(R.drawable.ic_error_outline_24, R.color.k2go_clay)
                .setNegative(R.string.k2go_damaged_close, () -> finishAffinity())
                .setCancelable(false);
        org.appdevforall.k2go.ui.dialog.BrandDialog.OnClick recover = () -> {
            SetupLibraryActivity.recover(this);   // ADFA-5150: the shared route
            finish();   // the dialog closes so the user can't fall back onto the held gate
        };
        if (org.appdevforall.k2go.InstallGuard.isCloneDamaged(this)) {
            // K2GO-562: the user knows what stopped (their copy), so retrying it comes first; no report.
            String copyId = org.appdevforall.k2go.InstallGuard.cloneCopyId(this);   // K2GO-481: name the copy
            d.setTitle(R.string.k2go_damaged_clone_title)
                    .setMessage(copyId != null ? getString(R.string.k2go_damaged_clone_body_id, copyId)
                            : getString(R.string.k2go_damaged_clone_body))
                    .setPositive(R.string.k2go_damaged_clone_retry, () -> {
                        startActivity(cloneSetupIntent(this));
                        finish();
                    })
                    .setNeutral(R.string.k2go_damaged_recover, recover);
        } else {
            d.setTitle(R.string.k2go_damaged_title)
                    .setMessage(R.string.k2go_damaged_body)
                    .setPositive(R.string.k2go_damaged_recover, recover)
                    .setNeutral(R.string.k2go_damaged_report, () -> org.appdevforall.k2go.feedback.presentation.FeedbackFab
                            .sendFeedback(this, "install-failed",
                                    org.appdevforall.k2go.feedback.domain.FeedbackType.BUG,
                                    installFailureReport()))
                    .setDismissOnNeutral(false);
        }
        d.show();
    }

    /**
     * An install that stopped before it changed anything: say why, and that the library is intact.
     *
     * <p>Today only a reinstall that failed before the wipe (for example the space check) reaches
     * this dialog. The title says "not
     * installed" on purpose (the user arrives here from the install wizard); it may become "not
     * reinstalled". Do not reuse this title for other cases: each case (first install, reinstall
     * before / after the wipe, content) gets its own title on this same base, with the reason below.
     */
    private void showInstallRefusedDialog(String reason) {
        if (isFinishing()) return;
        String kept = getString(R.string.k2go_install_refused_kept);
        String body = (reason == null || reason.isEmpty()) ? kept : reason + "\n\n" + kept;
        new org.appdevforall.k2go.ui.dialog.BrandDialog(this)
                .setIcon(R.drawable.ic_error_outline_24, R.color.k2go_clay)
                .setTitle(R.string.k2go_install_refused_title)
                .setMessage(body)
                .setPositive(android.R.string.ok, (org.appdevforall.k2go.ui.dialog.BrandDialog.OnClick) null)
                .show();
    }

    /** The Clone tab for a phone with no usable system: setup mode skips the damaged dialog on arrival. */
    public static Intent cloneSetupIntent(Context ctx) {
        return new Intent(ctx, LibraryActivity.class)
                .putExtra(EXTRA_TAB, R.id.nav_clone)
                .putExtra(EXTRA_SETTING_UP, true);
    }

    /**
     * ADFA-5119: what the install was doing when it gave up, as the body of a report.
     *
     * <p>The log is already in memory — {@code LogRepository} collects the pipeline's lines for the
     * in-app view — and the failure path does not kill the process, so it is still there when this
     * dialog appears. Only the tail: the interesting part of a download failure is its last seconds,
     * and a two-thousand-line body is a report nobody reads.
     */
    private String installFailureReport() {
        java.util.List<String> all = org.appdevforall.k2go.LogRepository.get().snapshot();
        int from = Math.max(0, all.size() - 80);
        StringBuilder sb = new StringBuilder("Install did not finish. Last lines:\n");
        for (int i = from; i < all.size(); i++) sb.append(all.get(i)).append('\n');
        return sb.toString();
    }

    /** ADFA-5023: while the boot gate is up during an install/reinstall (e.g. "wiping old system"), Back
     *  must NOT walk back out through the setup screens — you're in "let me work" territory. Send the app
     *  to the background instead (reopening resumes the gate); the install keeps running. Outside an
     *  install, Back behaves normally. */
    @Override
    public void onBackPressed() {
        if (installing && !gateDismissed) { moveTaskToBack(true); return; }
        super.onBackPressed();
    }

    private boolean reduceMotion() {
        // ADFA-5143: the reading moved to util/Motion so the clone screen answers this the same way
        // this one does, instead of keeping a private copy of the same setting.
        return org.appdevforall.k2go.util.Motion.reduced(this);
    }

    /** ADFA-4837 / ADFA-5343 (Phase 4d-2): true while a server start is actually in progress (header shows
     *  "Starting…"). Now reads the reconciler's published state instead of the retired poll's
     *  targetServerState: the reconciler wants it up (desired) and it is not up yet. */
    public boolean isServerStarting() {
        return org.appdevforall.k2go.env.ServerLifecycleReconciler.get().lastDesiredUp()
                && !ServerStateRepository.get().current().alive;
    }

    /** ADFA-4956: expose the ServerController so Clone can quiesce/boot the environment via the
     *  unconditional startEnvironment()/stopEnvironment() (never the toggle). */
    public ServerController server() { return serverController; }

    /** ADFA-4837: can we safely (re)start the server from the Library home? Only when it's installed,
     *  really idle, and nothing else is in flight — so a retry can never stack over a stop/install. */
    public boolean canStartServer() {
        return !closing
                && !ServerStateRepository.get().current().alive
                && !InstallProgressRepository.get().isRunning()
                && !org.appdevforall.k2go.InstallGuard.isLive(this)   // ADFA-5343 (Phase 5a): don't start over a LIVE install; an interrupted one is recovery's to resolve
                // ADFA-5143: the module-queue and environment-lock checks below matter because this
                // method was a PARTIAL guard — missing them, it said yes where a start is actually unsafe,
                // and the header offered a Retry that flickered and did nothing. The start was never in
                // danger; the button was a lie about it. (ADFA-5343 Phase 5b: the old
                // handleServerLaunchClick this once mirrored is gone; Retry now sets desired via the
                // reconciler, but the gate on "is anything in flight?" still belongs here.)
                //
                // ownerHeld covers a clone on either side without knowing anything about clones:
                // Owner.CLONE is in the enum and both sides acquire it (CloneFragment:354 and :936).
                && !org.appdevforall.k2go.install.presentation.ModuleQueueRepository.get().isRunning()
                && !org.appdevforall.k2go.env.EnvironmentLock.ownerHeld(this)
                && org.appdevforall.k2go.SystemStateEvaluator.isSystemInstalled(this);
    }

    /**
     * ADFA-5143: take the user to the Clone tab, where a transfer in flight actually lives.
     *
     * <p>The Home header offers this instead of a restart during a transfer. For the receiver it is
     * the only place the progress exists; for the donor it is where the QR and Stop are — which is
     * why Stop is not copied onto the header. Navigating to a control beats owning a second one.
     */
    public void openCloneTab() {
        currentTab = R.id.nav_clone;
        showTab(currentTab);
        syncSelection(currentTab);
    }

    /** ADFA-5151: land on Home/Library — the success exit of a clone-receive (a system now exists),
     *  mirroring the install index's goHome. The server was booted by CloneFragment.releaseCloneEnv,
     *  so LibraryHomeFragment refreshes onto the new system. */
    public void openLibraryTab() {
        currentTab = R.id.nav_library;
        showTab(currentTab);
        syncSelection(currentTab);
    }

    /** ADFA-4837: header "Couldn't start — tap to retry" action. Safe no-op unless truly idle. */
    public void startServer() {
        if (!canStartServer()) return;
        // ADFA-5343 (Phase 4c/4d): the last-defense Retry — set desired=UP and kick an immediate reconcile
        // so it acts now, not on the next tick. A set-desired + nudge, never a raw start/stop. The
        // "Starting" header now derives from the reconciler (isServerStarting), so no targetServerState.
        org.appdevforall.k2go.env.ServerLifecycleReconciler r =
                org.appdevforall.k2go.env.ServerLifecycleReconciler.get();
        r.setUserWantsOn(this, true);
        r.requestReconcileNow();
    }

    /** Settings "Turn off K2Go": full-screen closing scene + graceful teardown, then leave. */
    public void turnOffK2Go() {
        if (closing) return;
        closing = true;
        // K2GO-470: a terminal "off" takes the hotspot radio down too. The Wi-Fi Direct group is
        // autonomous and outlives the process, so tear it down now (concurrent with the box stop) and
        // confirm it before exit (finishAndExit waits on this). Fires at once when no hotspot is up.
        LocalHotspotManager.get().stop(() -> hotspotTornDown = true);
        org.appdevforall.k2go.networkpolicy.presentation.MeteredNetworkObserver.clearNotice(this);   // K2GO-580
        org.appdevforall.k2go.RsyncManager.deleteDaemonLog(this);   // K2GO-584: no share log after Turn off
        org.appdevforall.k2go.RsyncManager.deleteSecrets(this);     // K2GO-481: no rsync password after Turn off
        // ADFA-4834: minimal shutdown feedback — a status line + the service currently stopping,
        // shown over the exit animation and kept until the environment is really stopped, so we
        // never bounce back to the Library mid-shutdown. Works with or without the Lottie.
        stopBootEllipsis();   // ADFA-4837: leaving boot; the shutdown line owns the status now
        if (installProgress != null) {
            installProgress.setVisibility(View.VISIBLE);
            if (installStatus != null) installStatus.setText(getString(R.string.server_shutting_down));
            if (installDetail != null) installDetail.setText("");
            if (installBar != null) installBar.setVisibility(View.GONE);
            showVersionLine();
        }
        if (bootGate != null && !reduceMotion()) {
            bootGate.setVisibility(View.VISIBLE);
            setGateStatusBar(true);   // closing scene re-shows the white paper; keep status-bar icons visible
            bootGate.removeAllAnimatorListeners();
            bootGate.setRepeatCount(LottieDrawable.INFINITE);
            bootGate.setMinAndMaxFrame("C_EXIT_LOOP");
            bootGate.playAnimation();
        }
        // ADFA-5343 (Phase 4c): the user's off is an intent — set desired=DOWN and let the reconciler stop
        // the box (graceful pdsm stop + proot teardown). The close scene stays observer-driven
        // (closing && !alive -> onClosedReady), fed by the reconciler's stop making alive=false.
        org.appdevforall.k2go.env.ServerLifecycleReconciler.get().setUserWantsOn(this, false);
        if (!ServerStateRepository.get().current().alive) {
            onClosedReady();   // already down — nothing to stop
        }
        // The real close is driven by the server-alive observer (closing && !alive -> onClosedReady).
        // A graceful stop can take ~40s (kolibri), so keep only a long last-resort safety; the old 15s
        // fired mid-stop and dumped the user back on the Library.
        new Handler(Looper.getMainLooper()).postDelayed(this::onClosedReady, 120000L);
    }

    private void onClosedReady() {
        if (closedDone) return;
        closedDone = true;
        if (bootGate == null) { finishAndExit(); return; }
        if (reduceMotion()) { finishAndExit(); return; }
        bootGate.removeAllAnimatorListeners();
        bootGate.setRepeatCount(0);
        bootGate.setMinAndMaxFrame("D_CLOSED_FLIP");
        bootGate.addAnimatorListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) { finishAndExit(); }
        });
        bootGate.playAnimation();
    }

    /**
     * ADFA-4834: "Turn off" means off. finishAndRemoveTask() alone only drops the UI/task — the
     * process (and its worker threads) lingers idle, so the app looks "still on" and re-shows a
     * stale, server-down Library on return. Remove the task, then terminate the process. The
     * watchdog (START_STICKY) is already stopped by the teardown, so nothing revives us.
     */
    private void finishAndExit() {
        finishAndRemoveTask();
        // K2GO-470: keep the original settle delay, then do not kill the process until the hotspot
        // teardown (Wi-Fi Direct removeGroup) has confirmed, so no AP keeps broadcasting after "Turn
        // off". Bounded so a stalled teardown can never hang the exit.
        new Handler(Looper.getMainLooper()).postDelayed(() -> awaitHotspotThenKill(0), 200L);
    }

    // K2GO-470: poll the one-shot teardown latch set by the turn-off hotspot stop, then terminate.
    private void awaitHotspotThenKill(int waitedMs) {
        if (hotspotTornDown || waitedMs >= 3000) {
            android.os.Process.killProcess(android.os.Process.myPid());
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> awaitHotspotThenKill(waitedMs + 100), 100L);
    }

    // --- ServerController.Host (shell: pulses / LEDs are no-ops for now) --------
    @Override public void addToLog(String message) { Log.d(TAG, message); }
    @Override public void startFusionPulse() { }
    @Override public void stopBtnProgress() { }
    @Override public void updateConnectivityLeds(boolean wifiOn, boolean hotspotOn) { }
    @Override public void refreshServerUi() { }

    // ADFA-4837: a start began — show an animated "Starting your library…" immediately so the ~15s
    // before the first pdsm line isn't a blank, frozen-looking screen.
    @Override public void onStartupBegan() {
        if (closing || installing || gateDismissed || installProgress == null) return;
        installProgress.setVisibility(View.VISIBLE);
        if (installBar != null) installBar.setVisibility(View.GONE);
        if (installDetail != null) installDetail.setText("");
        startBootEllipsis();
    }

    /** The boot gate shows the exact app build on its own line, under the service line. */
    private void showBootVersion() {
        onStartupBegan();
        if (closing || installing || gateDismissed) return;
        showVersionLine();
    }

    /** The exact app build, under the service line; shown on the boot and the shutdown screens. */
    private void showVersionLine() {
        if (bootVersion == null) return;
        bootVersion.setText(org.appdevforall.k2go.BuildConfig.VERSION_NAME);
        bootVersion.setVisibility(View.VISIBLE);
    }

    // ADFA-4837: boot progress — show which service is starting under the boot animation, mirroring
    // the shutdown line, so start/close feel symmetric. Only during the initial boot gate (not during
    // an install, which owns the same overlay, and not while closing). The service comes from the boot
    // output the environment already prints (pdsmLines); this screen only displays it.
    private void showBootService(String service) {
        if (closing || installing || gateDismissed || installProgress == null) return;
        installProgress.setVisibility(View.VISIBLE);
        if (installBar != null) installBar.setVisibility(View.GONE);
        startBootEllipsis();   // keep the status line animating; the service shows below
        if (installDetail != null) installDetail.setText(service);
    }

    /** ADFA-4837/4947: cycle "Starting your library" + . / .. / … on the boot status line. */
    private void startBootEllipsis() {
        if (readingEllipsis != null) readingEllipsis.stop();   // boot and reading never run at once
        if (bootEllipsis != null) bootEllipsis.start(getString(R.string.k2go_starting_library));
    }

    private void stopBootEllipsis() {
        if (bootEllipsis != null) bootEllipsis.stop();
        if (readingEllipsis != null) readingEllipsis.stop();
    }

    /** ADFA-4915/4947: animate "reading" + . / .. / … on the DETAIL line while the archive is listed. */
    private void startReadingEllipsis(final String base) {
        if (bootEllipsis != null) bootEllipsis.stop();
        if (readingEllipsis != null) readingEllipsis.start(base);
    }

}
