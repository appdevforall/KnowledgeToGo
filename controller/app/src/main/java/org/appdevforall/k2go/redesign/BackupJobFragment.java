/*
 * ============================================================================
 * Name        : BackupJobFragment.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-4952 / 4957 / 4961. Backup OR Restore operation screen (mode arg), styled as a
 *               compact copy of the module-install template (fragment_k2go_backup_job.xml): title +
 *               subtitle, the shared working Lottie with the app logo, a fixed 2-line status line, the
 *               "this takes time" card, and a Finish button. There is no Start button — the intro card
 *               is the trigger, so this screen auto-opens the file picker on a fresh entry.
 *
 *               Flow: pick (SAF) -> DeepOpService owns the kill-sensitive work off the UI -> this screen
 *               observes DeepOpProgressRepository (re-binds after recreation / notification return). At
 *               the terminal state it shows the result and STAYS (like the module card); Finish returns
 *               to the bifurcation (BackupRestoreFragment), which then runs the index-style "returning
 *               to Home" countdown. Back while running is consumed with a styled snackbar (hard gate).
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.airbnb.lottie.LottieAnimationView;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.a11y.presentation.ProgressSpeaker;
import org.appdevforall.k2go.backup.data.SiblingFinder;
import org.appdevforall.k2go.backup.domain.ArchivePair;
import org.appdevforall.k2go.deepop.DeepOpProgressRepository;
import org.appdevforall.k2go.deepop.DeepOpService;
import org.appdevforall.k2go.deepop.DeepOpState;
import org.appdevforall.k2go.env.EnvironmentLock;
import org.appdevforall.k2go.ui.dialog.BrandDialog;
import org.appdevforall.k2go.util.AppExecutors;
import org.appdevforall.k2go.util.Snackbars;

public class BackupJobFragment extends Fragment {

    private static final String ARG_MODE = "mode";
    public static final String MODE_BACKUP = "backup";
    public static final String MODE_RESTORE = "restore";

    public static BackupJobFragment newInstance(String mode) {
        BackupJobFragment f = new BackupJobFragment();
        Bundle b = new Bundle();
        b.putString(ARG_MODE, mode);
        f.setArguments(b);
        return f;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private String mode;
    private LottieAnimationView anim;
    private TextView title, sub, status, finish;
    private View waitCard;   // "this can take a while" — only true while it is still running
    /** K2GO-372: determinate progress, hidden until the op reports a percent it can stand behind. */
    private View progressRow;
    private com.google.android.material.progressindicator.LinearProgressIndicator progress;
    private TextView progressPct;
    /** K2GO-384: per-pass ETA caption next to the percent; blank when the pass can't estimate yet. */
    private TextView progressEta;
    /** K2GO-384: on-screen Cancel, shown only while a RESTORE is running and still before the extract. */
    private View cancel;
    /** K2GO-384: the current pass's cancel semantics (single source = DeepOpState.cancelKind). */
    private DeepOpState.CancelKind lastCancelKind = DeepOpState.CancelKind.NONE;
    private org.appdevforall.k2go.util.EllipsisAnimator statusDots;
    private boolean running = false;
    private long lastSeq = -1L;
    private boolean leaveWarned = false;   // ADFA-4971: first Back reassures, later Backs background the app
    private androidx.activity.OnBackPressedCallback backGate;

    // K2GO-570: a backup writes two files (X.tar.gz, X.tar.json), so the user picks a folder.
    private final ActivityResultLauncher<Uri> pickFolder =
            registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
                if (uri == null) { popToIntro(false); return; }
                org.appdevforall.k2go.backup.data.BackupFolder.remember(requireContext(), uri);
                startBackup(uri);
            });
    private final ActivityResultLauncher<String[]> openDoc =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) onRestorePicked(uri); else popToIntro(false);
            });

    // K2GO-569: the second file of a pair, when the app cannot read the folder of the first one.
    private final OpenNear openNear = new OpenNear();
    private Uri pairFirst;              // the file the user picked first
    private boolean pairWantsTarball;   // true: the first was the companion; false: it was the tarball
    private static final String STATE_PAIR_FIRST = "pair_first";
    private static final String STATE_PAIR_WANTS_TARBALL = "pair_wants_tarball";
    private final ActivityResultLauncher<String[]> openSecond =
            registerForActivityResult(openNear, uri -> {
                final Uri first = pairFirst;
                pairFirst = null;
                if (first == null) { popToIntro(false); return; }
                if (pairWantsTarball) {
                    if (uri != null) prepareRestore(uri, first); else popToIntro(false);
                } else {
                    prepareRestore(first, uri);   // no pick: the full path
                }
            });

    @Override
    public void onCreate(@Nullable Bundle s) {
        super.onCreate(s);
        // K2GO-569: the second picker can outlive this instance (a recreation while it is open).
        if (s != null && s.getString(STATE_PAIR_FIRST) != null) {
            pairFirst = Uri.parse(s.getString(STATE_PAIR_FIRST));
            pairWantsTarball = s.getBoolean(STATE_PAIR_WANTS_TARBALL);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        if (pairFirst != null) {
            out.putString(STATE_PAIR_FIRST, pairFirst.toString());
            out.putBoolean(STATE_PAIR_WANTS_TARBALL, pairWantsTarball);
        }
    }

    /** OpenDocument that starts in the folder of the first file (API 26+). */
    private static final class OpenNear extends ActivityResultContracts.OpenDocument {
        Uri near;

        @NonNull
        @Override
        public android.content.Intent createIntent(@NonNull android.content.Context context, @NonNull String[] input) {
            android.content.Intent i = super.createIntent(context, input);
            if (near != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, near);
            }
            return i;
        }
    }

    private boolean isRestore() { return MODE_RESTORE.equals(mode); }
    private EnvironmentLock.Owner myOwner() { return isRestore() ? EnvironmentLock.Owner.RESTORE : EnvironmentLock.Owner.BACKUP; }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle s) {
        mode = getArguments() != null ? getArguments().getString(ARG_MODE, MODE_BACKUP) : MODE_BACKUP;
        View v = inflater.inflate(R.layout.fragment_k2go_backup_job, container, false);
        anim = v.findViewById(R.id.k2go_bj_anim);
        // ADFA-4961: mode-specific working loop (box + streaming dots + glow); the app logo is composited
        // on top by the layout scaffold, same as the module-install template.
        anim.setAnimation(isRestore() ? R.raw.k2go_restore_loop : R.raw.k2go_backup_loop);
        anim.setRepeatCount(com.airbnb.lottie.LottieDrawable.INFINITE);
        anim.playAnimation();
        title = v.findViewById(R.id.k2go_bj_title);
        sub = v.findViewById(R.id.k2go_bj_sub);
        status = v.findViewById(R.id.k2go_bj_status);
        progressRow = v.findViewById(R.id.k2go_bj_progress_row);
        progress = v.findViewById(R.id.k2go_bj_progress);
        progressPct = v.findViewById(R.id.k2go_bj_progress_pct);
        progressEta = v.findViewById(R.id.k2go_bj_progress_eta);
        cancel = v.findViewById(R.id.k2go_bj_cancel);
        finish = v.findViewById(R.id.k2go_bj_finish);
        waitCard = v.findViewById(R.id.k2go_bj_wait_card);
        statusDots = new org.appdevforall.k2go.util.EllipsisAnimator(status);

        title.setText(getString(isRestore() ? R.string.k2go_br_restore_title : R.string.k2go_br_backup_title));
        sub.setText(getString(isRestore() ? R.string.k2go_br_restore_sub : R.string.k2go_br_backup_sub));
        finish.setOnClickListener(x -> popToIntro(true));
        cancel.setOnClickListener(x -> onCancelTapped());

        // Hard gate: while the op runs, back is consumed with a styled snackbar (module-index behavior).
        backGate = new androidx.activity.OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() {
                // ADFA-4971: confine like the module index (SetupProgressActivity.onBackPressed) — but
                // only once the SERVICE owns the op (there is a notification and the work survives
                // backgrounding). Then the op runs with the server stopped, and walking Back to a
                // server-down Home is what triggered the false "reinstall" recovery: first Back
                // reassures with the soft hint, every Back after sends the app to the background — never
                // in-app nav to Home. During the pre-service copy+validate phase (restore) there's no
                // notification yet and nothing is destructive, so a Back there just cancels to the
                // bifurcation.
                DeepOpState cur = DeepOpProgressRepository.get().current();
                if (cur.owner == myOwner() && cur.isRunning()) {
                    if (!leaveWarned) {
                        leaveWarned = true;
                        Snackbars.make(requireActivity().findViewById(android.R.id.content),
                                isRestore() ? R.string.k2go_br_leave_restore : R.string.k2go_br_leave_backup).show();
                    } else {
                        requireActivity().moveTaskToBack(true);
                    }
                } else {
                    popToIntro(false);
                }
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), backGate);

        DeepOpState cur = DeepOpProgressRepository.get().current();
        lastSeq = cur.seq;
        DeepOpProgressRepository.get().state().observe(getViewLifecycleOwner(), this::onDeepOpState);

        if (cur.owner == myOwner() && cur.isRunning()) {
            beginRunning();                                   // deep-link / recreation into a live op
            setStatusAnimated(cur.step);
        } else if (s != null && cur.owner == myOwner() && cur.isTerminal()) {
            // K2GO-384: a CANCELLED terminal returns to the bifurcation even when the fragment is recreated
            // exactly at it (config change) -- the decision lives on the phase, not a fragment flag.
            if (cur.phase == DeepOpState.Phase.CANCELLED) v.post(() -> popToIntro(false));
            else showTerminal(cur.phase == DeepOpState.Phase.SUCCESS, cur.message);   // recreated at the result
        } else if (s == null) {
            v.post(this::launchPicker);                       // fresh entry: the intro card is the Start
        }
        return v;
    }

    private void launchPicker() {
        if (EnvironmentLock.isHeld(requireContext())) {   // another deep-env op owns the environment
            Snackbars.make(requireView(), org.appdevforall.k2go.util.BusyMessage.resFor(requireContext())).show();
            popToIntro(false);
            return;
        }
        if (isRestore()) {
            openDoc.launch(new String[]{"application/gzip", "application/x-gzip", "*/*"});
            return;
        }
        Uri folder = org.appdevforall.k2go.backup.data.BackupFolder.get(requireContext());
        if (folder != null) {
            pickFolder.launch(folder);
            return;
        }
        // K2GO-570: the picker opens on Download, which Android refuses as a folder; say so first.
        new BrandDialog(requireContext())
                .setTitle(R.string.k2go_br_folder_title)
                .setMessage(R.string.k2go_br_folder_msg)
                .setPositive(R.string.k2go_br_folder_choose, BrandDialog.Role.PRIMARY, () -> pickFolder.launch(null))
                .setNegative(R.string.cancel, () -> popToIntro(false))
                .setOnCancel(() -> popToIntro(false))
                .show();
    }

    // ---- BACKUP ----
    private void startBackup(Uri uri) {
        if (!isAdded()) return;
        beginRunning();
        setStatusAnimated(getString(R.string.k2go_br_status_stopping));
        DeepOpService.startBackup(requireContext(), uri);
    }

    // ---- RESTORE: destructive confirm FIRST, then the service does every slow read ----

    /**
     * K2GO-372: ask before reading, not after.
     *
     * <p>This used to copy the picked file into the cache and fully validate it — two complete reads of
     * a multi-gigabyte archive, three silent minutes — and only then show the destructive confirm. That
     * forced the user to stay and watch a motionless screen for the one question the archive's content
     * does not answer: do you want to replace your system? The confirm needs the file's name, not its
     * bytes, so it is asked here and everything slow happens afterwards, in {@link DeepOpService}, with
     * progress and a notification to come back to.
     *
     * <p>Confirming is still not the point of no return: the extractor checks identity, then the whole
     * listing, and fails closed before it writes anything ({@code TarExtractor}). A rejected archive
     * leaves the current system untouched, which is what made the pre-flight pass safe to delete rather
     * than merely move — it was a second place answering a question the extractor already answers.
     */
    /**
     * K2GO-569: the user picks one file of a pair; the app finds the other one by name. A tarball
     * with its X.tar.json or X.tar.gz.minisig restores in two passes; a tarball alone in three.
     * The lookup is provider IPC and disk access, so it runs off the main thread.
     */
    private void onRestorePicked(Uri picked) {
        if (!isAdded()) return;
        final android.content.Context ctx = requireContext().getApplicationContext();
        AppExecutors.get().io().execute(() -> {
            final String name = SiblingFinder.displayName(ctx, picked);
            final ArchivePair.Kind kind = ArchivePair.kind(name);
            final boolean canSee = SiblingFinder.canSeeSiblings(ctx, picked);
            Uri found = null;
            if (kind == ArchivePair.Kind.TARBALL) {
                found = SiblingFinder.find(ctx, picked, ArchivePair.json(name));
                if (found == null) found = SiblingFinder.find(ctx, picked, ArchivePair.signature(name));
            } else if (kind != ArchivePair.Kind.OTHER) {
                found = SiblingFinder.find(ctx, picked, ArchivePair.tarball(name));
            }
            final Uri sibling = found;
            main.post(() -> onPairLookedUp(picked, name, kind, canSee, sibling));
        });
    }

    private void onPairLookedUp(Uri picked, String name, ArchivePair.Kind kind, boolean canSee, @Nullable Uri sibling) {
        if (!isAdded()) return;
        if (kind == ArchivePair.Kind.TARBALL) {
            if (sibling != null || canSee) {
                prepareRestore(picked, sibling);
            } else {
                askForSecond(picked, false, getString(R.string.k2go_br_pair_companion_title),
                        getString(R.string.k2go_br_pair_companion_msg, ArchivePair.json(name), ArchivePair.signature(name)),
                        R.string.k2go_br_pair_skip);
            }
        } else if (kind == ArchivePair.Kind.OTHER) {
            prepareRestore(picked, null);   // not a pair file: the extractor judges it
        } else if (sibling != null) {
            prepareRestore(sibling, picked);
        } else if (canSee) {
            Snackbars.make(requireView(), getString(R.string.k2go_br_pair_missing, ArchivePair.tarball(name))).show();
            popToIntro(false);
        } else {
            askForSecond(picked, true, getString(R.string.k2go_br_pair_tarball_title),
                    getString(R.string.k2go_br_pair_tarball_msg, ArchivePair.tarball(name)), R.string.cancel);
        }
    }

    private void askForSecond(Uri first, boolean wantsTarball, String title, String message, int noRes) {
        pairFirst = first;
        pairWantsTarball = wantsTarball;
        new BrandDialog(requireContext())
                .setTitle(title)
                .setMessage(message)
                .setPositive(R.string.k2go_br_pair_select, BrandDialog.Role.PRIMARY, () -> {
                    openNear.near = first;
                    openSecond.launch(new String[]{"*/*"});
                })
                .setNegative(noRes, () -> {
                    pairFirst = null;
                    if (wantsTarball) popToIntro(false); else prepareRestore(first, null);
                })
                .setOnCancel(() -> {
                    pairFirst = null;
                    popToIntro(false);
                })
                .show();
    }

    private void prepareRestore(Uri uri, @Nullable Uri companion) {
        if (!isAdded()) return;
        new BrandDialog(requireContext())
                .setTitle(getString(R.string.k2go_br_restore_title))
                .setMessage(getString(R.string.k2go_br_restore_warn))
                .setPositive(R.string.k2go_br_restore_confirm, BrandDialog.Role.DESTRUCTIVE, () -> {
                    beginRunning();
                    // K2GO-448: same "[1/3]" prefix the service posts, from the same source, so the
                    // optimistic status matches instead of flashing an unprefixed "Copying the file".
                    setStatusAnimated(org.appdevforall.k2go.deploy.domain.ExtractProgress.stepped(
                            DeepOpService.COPY_PASS, DeepOpService.restorePasses(companion != null),
                            getString(R.string.k2go_br_status_copying)));
                    DeepOpService.startRestore(requireContext(), uri, companion);
                })
                .setNegative(R.string.cancel, () -> popToIntro(false))
                .show();
    }

    /**
     * K2GO-372: show the bar only for a percent the op actually measured.
     *
     * <p>A negative percent means the step cannot say how far along it is, and a bar frozen at zero
     * reads as a stall — worse than no bar. Those steps keep the animation above instead.
     */
    private void showProgress(int percent, long etaSeconds) {
        if (progressRow == null) return;
        final boolean measurable = percent >= 0;
        progressRow.setVisibility(measurable ? View.VISIBLE : View.GONE);
        if (measurable) {
            progress.setProgressCompat(percent, true);
            progressPct.setText(percent + "%");   // matches the module-install and maps screens
        }
        // K2GO-384: the per-pass ETA ("~2 min"), reusing the install screens' EtaText so the wording
        // lives in one place. Blank (unknown, or not measurable yet) leaves the slot empty rather than
        // showing a stale estimate — the bar and % already carry the progress.
        if (progressEta != null) {
            progressEta.setText(measurable
                    ? org.appdevforall.k2go.install.presentation.EtaText.of(requireContext(), etaSeconds)
                    : "");
        }
    }

    // ---- observe the app-scoped op state (DeepOpService is the writer) ----
    private void onDeepOpState(DeepOpState st) {
        if (st == null || !isAdded() || st.owner != myOwner()) return;
        if (st.isRunning()) {
            if (!running) beginRunning();
            setStatusAnimated(st.step);
            showProgress(st.percent, st.etaSeconds);
            ProgressSpeaker.report(status, "deep-op", null, st.step, st.percent, false);
            lastCancelKind = st.cancelKind;   // K2GO-384: track the current pass's cancel semantics
            updateCancelVisibility();
        } else if (st.isTerminal() && st.seq > lastSeq) {
            lastSeq = st.seq;
            showProgress(-1, -1L);   // K2GO-372: a finished op has no bar to keep filling
            // K2GO-384: a user cancel in the safe zone is its own terminal (CANCELLED) -- return to the
            // bifurcation, not a "something went wrong" screen. The service owns that distinction now (the
            // phase), so it holds across a config change. FAILED (a real error, or the acknowledged
            // destructive cancel's "damaged" message) and SUCCESS both show a terminal.
            if (st.phase == DeepOpState.Phase.CANCELLED) {
                ProgressSpeaker.forget(getView(), "deep-op");
                popToIntro(false);
                return;
            }
            showTerminal(st.phase == DeepOpState.Phase.SUCCESS, st.message);
        }
    }

    private void beginRunning() {
        running = true;
        leaveWarned = false;   // ADFA-4971: each op's first Back re-warns before backgrounding
        if (backGate != null) backGate.setEnabled(true);
        finish.setVisibility(View.GONE);
        if (waitCard != null) waitCard.setVisibility(View.VISIBLE);
        if (anim != null) anim.playAnimation();
        updateCancelVisibility();
    }

    private void showTerminal(boolean ok, String message) {
        running = false;
        if (cancel != null) cancel.setVisibility(View.GONE);   // K2GO-384: no cancel once the op has ended
        if (backGate != null) backGate.setEnabled(false);   // done → back / Finish returns to the bifurcation
        if (statusDots != null) statusDots.stop();
        if (anim != null) anim.pauseAnimation();
        title.setText(getString(ok ? R.string.k2go_br_done_title : R.string.k2go_br_failed_title));
        status.setText(message);
        ProgressSpeaker.report(status, "deep-op", title.getText(), message, -1, false);
        status.setTextColor(ContextCompat.getColor(requireContext(), ok ? R.color.k2go_leaf : R.color.k2go_amber_text));
        // The card asks the user to keep the app open because the op is still running; once it has
        // finished it is telling them to wait for something that already happened.
        if (waitCard != null) waitCard.setVisibility(View.GONE);
        finish.setVisibility(View.VISIBLE);
    }

    private void setStatusAnimated(String text) {
        status.setTextColor(ContextCompat.getColor(requireContext(), R.color.k2go_muted));
        if (statusDots != null) statusDots.start(text);
    }

    /**
     * K2GO-384: on a cancellable pass (copy / stopping / verify) Cancel HOLDS the run -- the service pauses
     * the copy loop or blocks the verify->extract boundary, so nothing advances into the destructive extract
     * while the user decides -- and shows a light M3 dialog: Keep restoring (continue) / Cancel restore
     * (abort, system unchanged). During the DESTRUCTIVE extract, Cancel instead shows the acknowledged
     * force-cancel dialog (red + checkbox), which leaves the system damaged for recovery.
     */
    private void onCancelTapped() {
        if (!isAdded()) return;
        // K2GO-384: backup is read-only + single-pass, so its cancel is trivially safe -- a light guard dialog
        // (against an accidental tap), then stop tar + remove the incomplete file. No hold/pause, no phases.
        if (!isRestore()) { showBackupCancelDialog(); return; }
        if (lastCancelKind == DeepOpState.CancelKind.DESTRUCTIVE) { showDestructiveCancelDialog(); return; }
        if (lastCancelKind != DeepOpState.CancelKind.CANCELLABLE) return;
        sendToService(DeepOpService.ACTION_CANCEL);   // hold the run while the user decides (no race)
        // K2GO-384: non-cancelable -- the run is HELD (copy paused / verify blocked at the boundary) the moment
        // this shows, so the user MUST resolve it. A scrim/Back dismiss would leave pauseRequested set and hang
        // the restore forever; forcing a Keep/Cancel choice closes that lifecycle gap.
        new BrandDialog(requireContext())
                .setCancelable(false)
                .setTitle(getString(R.string.k2go_br_cancel_title))
                .setMessage(getString(R.string.k2go_br_cancel_body))
                .setPositive(R.string.k2go_br_cancel_confirm, () -> {
                    if (cancel != null) cancel.setEnabled(false);
                    sendToService(DeepOpService.ACTION_CANCEL_CONFIRM);   // abort -> CANCELLED terminal -> bifurcation
                })
                .setNegative(R.string.k2go_br_cancel_keep, () -> sendToService(DeepOpService.ACTION_RESUME))
                .show();
    }

    private void sendToService(String action) {
        if (!isAdded()) return;
        requireContext().startService(
                new android.content.Intent(requireContext(), DeepOpService.class).setAction(action));
    }

    /**
     * K2GO-384: backup is read-only, so cancelling is always safe -- this dialog only guards an accidental tap.
     * Confirming stops the backup and removes the incomplete file (the default; a partial archive is useless).
     * Cancelable: nothing is paused, so a scrim/Back dismiss simply keeps the backup running.
     */
    private void showBackupCancelDialog() {
        new BrandDialog(requireContext())
                .setTitle(getString(R.string.k2go_br_cancel_backup_title))
                .setMessage(getString(R.string.k2go_br_cancel_backup_body))
                .setPositive(R.string.k2go_br_cancel_backup_confirm, () -> {
                    if (cancel != null) cancel.setEnabled(false);
                    sendToService(DeepOpService.ACTION_CANCEL);   // stop tar -> incomplete file removed -> CANCELLED
                })
                .setNegative(R.string.k2go_br_cancel_backup_keep, null)   // dismiss = keep backing up
                .show();
    }

    /**
     * K2GO-384: cancelling DURING the extract is destructive -- the rootfs is being overwritten. A strong
     * M3 dialog: RED confirm (colorError) gated by an acknowledgement checkbox. Confirming force-cancels the
     * extract (kills tar mid-write); the system is left torn and reinstalls itself on next boot (InstallGuard).
     * Unlike the trivial cancel, this keeps a terminal so the user is told the system will be reinstalled.
     */
    private void showDestructiveCancelDialog() {
        if (!isAdded()) return;
        // K2GO-384: a checkbox-gated destructive confirm. The acknowledgement is required (the shared dialog
        // blocks the RED confirm and shows the inline "please tick" note until it is checked); the red comes
        // from BrandDialog's DESTRUCTIVE role.
        new BrandDialog(requireContext())
                .setTitle(R.string.k2go_br_cancel_title)
                .setMessage(R.string.k2go_br_cancel_extract_body)
                .setCheckbox(R.string.k2go_br_cancel_extract_ack, false)
                .requireCheckbox(R.string.k2go_br_cancel_extract_need_ack)
                .setDestructive(R.string.k2go_br_cancel_confirm, checked -> {
                    // K2GO-384: the destructive kill ends as FAILED with the "damaged" message (non-empty), so
                    // the terminal shows -- the user sees "the next launch will start recovery".
                    if (cancel != null) cancel.setEnabled(false);
                    sendToService(DeepOpService.ACTION_FORCE_CANCEL);
                })
                .setNegative(R.string.k2go_br_cancel_keep, null)
                .show();
    }

    /** K2GO-384: Cancel is shown while the current pass is cancellable (PAUSABLE copy or ABORTABLE
     *  verify/stopping). It hides at the destructive extract and when there is nothing to cancel. */
    private void updateCancelVisibility() {
        if (cancel == null || !isAdded()) return;
        boolean show = running && (lastCancelKind == DeepOpState.CancelKind.CANCELLABLE
                || lastCancelKind == DeepOpState.CancelKind.DESTRUCTIVE);
        cancel.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    /** Return to the bifurcation (BackupRestoreFragment). When {@code fromFinish}, arm the intro's
     *  index-style "returning to Home" countdown. */
    private void popToIntro(boolean fromFinish) {
        if (!isAdded()) return;
        if (fromFinish) BackupRestoreFragment.armReturnCountdown();
        androidx.fragment.app.FragmentManager fm = requireActivity().getSupportFragmentManager();
        if (fm.getBackStackEntryCount() > 0) {
            fm.popBackStack();
        } else {
            // Deep-linked straight to the job screen (no bifurcation underneath, e.g. the notification
            // reopen) — show the bifurcation so Finish always lands there (which then runs the countdown
            // to Home), never jumping straight Home.
            fm.beginTransaction().replace(R.id.k2go_setup_host, new BackupRestoreFragment()).commit();
        }
    }

    @Override public void onDestroyView() {
        if (statusDots != null) statusDots.stop();
        super.onDestroyView();
    }
}
