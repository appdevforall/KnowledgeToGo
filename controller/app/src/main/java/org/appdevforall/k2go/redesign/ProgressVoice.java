/*
 * ============================================================================
 * Name        : ProgressVoice.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-690. What the spoken progress says for each content or module job.
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.content.Context;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.a11y.presentation.ProgressSpeaker;
import org.appdevforall.k2go.forgejo.presentation.ForgejoSeedRepository;
import org.appdevforall.k2go.install.domain.DownloadHold;
import org.appdevforall.k2go.install.domain.ModuleDownloadProgress;
import org.appdevforall.k2go.install.presentation.ModuleQueueRepository;
import org.appdevforall.k2go.install.presentation.ModuleQueueState;
import org.appdevforall.k2go.kolibri.presentation.KolibriSeedState;

/**
 * One job shows on more than one screen (the index, its detail). Each screen reports it through this
 * class, so the words of a state are the same everywhere. It keeps no state: it reads the source of
 * the job at each call.
 */
public final class ProgressVoice {

    private ProgressVoice() {}

    /** The install of a proot module (maps too), from the install queue. */
    static void module(@NonNull View at, @NonNull String key) {
        ModuleQueueRepository repo = ModuleQueueRepository.get();
        ModuleQueueState mq = repo.current();
        if (!mq.batch.contains(key)) return;   // the queue of another run says nothing of this one
        if (mq.didFail(key)) {
            module(at, key, mq.wasCanceled(key) ? R.string.k2go_mod_phase_canceled : R.string.k2go_mod_phase_failed, -1, true);
        } else if (mq.isInstalling(key)) {
            boolean stalled = Boolean.TRUE.equals(repo.stalled().getValue());
            module(at, key, stalled ? R.string.k2go_mod_phase_stalled : R.string.k2go_mod_phase_installing, mq.percent, false);
        } else if (mq.phase == ModuleQueueState.Phase.DONE) {
            module(at, key, R.string.k2go_mod_phase_done, -1, true);
        } else if (!mq.passed(key)) {   // passed: the run tells its result at the end
            module(at, key, R.string.k2go_mod_phase_queued, -1, true);
        }
    }

    /** A module that could not start: the queue does not know it. */
    static void moduleStartFailed(@NonNull View at, @NonNull String key) {
        module(at, key, R.string.k2go_mod_phase_failed, -1, false);   // news, also with no state before it
    }

    private static void module(View at, String key, @StringRes int state, int percent, boolean atRest) {
        Context ctx = at.getContext();
        ModuleCards.Card c = ModuleCards.byKey(key);
        String name = c != null ? ctx.getString(c.titleRes) : key;
        ProgressSpeaker.report(at, "install:" + key, name, ctx.getString(state), percent, atRest);
    }

    /** The download of a module, before its role. */
    static void moduleDownload(@NonNull View at, @NonNull String key, @NonNull CharSequence title,
                               @Nullable ModuleDownloadProgress p) {
        String job = "download:" + key;
        if (p == null || !p.isRunning() || !p.isFor(key)) {
            ProgressSpeaker.forget(at, job);   // the install of the module speaks next
            return;
        }
        Context ctx = at.getContext();
        if (p.isHeld()) {
            ProgressSpeaker.report(at, job, title, ctx.getString(p.holdReason == DownloadHold.Reason.METERED_NO_CONSENT
                    ? R.string.k2go_dl_held_metered : R.string.k2go_dl_held_offline), -1, false);
        } else if (p.isPaused()) {
            ProgressSpeaker.report(at, job, title, ctx.getString(R.string.k2go_dl_paused_notif), p.percent, false);
        } else if (p.isReconnecting()) {
            ProgressSpeaker.report(at, job, title, ctx.getString(R.string.k2go_retrying), -1, false);
        } else {
            ProgressSpeaker.report(at, job, title, null, p.percent, false);
        }
    }

    /** The ZIM downloads. */
    public static void zim(@NonNull View at) {
        if (!ZimDownloadService.hasSession()) { ProgressSpeaker.forget(at, "zim"); return; }
        stream(at, "zim", R.string.k2go_gm_wikipedia_title, ZimDownloadService.isRunning(), ZimDownloadService.isPaused(),
                ZimDownloadService.reconnectAttempt() > 0, count(ZimDownloadService.status(), ZimDownloadService.FAILED),
                ZimDownloadService.isComplete(), ZimDownloadService.overallPercent());
    }

    /** The book downloads. */
    public static void books(@NonNull View at) {
        if (!BooksDownloadService.hasSession()) { ProgressSpeaker.forget(at, "books"); return; }
        stream(at, "books", R.string.k2go_gm_books_title, BooksDownloadService.isRunning(), BooksDownloadService.isPaused(),
                BooksDownloadService.reconnectAttempt() > 0, count(BooksDownloadService.status(), BooksDownloadService.FAILED),
                BooksDownloadService.isComplete(), BooksDownloadService.overallPercent());
    }

    /** The course downloads. */
    public static void courses(@NonNull View at, @Nullable KolibriSeedState s) {
        if (s == null || !s.hasSession()) { ProgressSpeaker.forget(at, "kolibri"); return; }
        if (s.isComplete() && s.failedCount() == 0 && s.partialCount() > 0) {
            ProgressSpeaker.report(at, "kolibri", at.getContext().getString(R.string.k2go_gm_courses_title),
                    at.getContext().getString(R.string.k2go_kolibri_partial_fmt, s.partialCount()), -1, true);
            return;
        }
        stream(at, "kolibri", R.string.k2go_gm_courses_title, !s.isComplete(), false, false,
                s.failedCount(), s.isComplete(), s.overallPercent());
    }

    private static void stream(View at, String job, @StringRes int name, boolean running, boolean paused,
                               boolean reconnecting, int failed, boolean complete, int percent) {
        Context ctx = at.getContext();
        boolean ended = complete || (!running && failed > 0);
        String state;
        if (ended && failed > 0) state = ctx.getString(R.string.k2go_setup_state_failed_fmt, failed);
        else if (ended) state = ctx.getString(R.string.k2go_setup_state_done);
        else if (paused) state = ctx.getString(R.string.k2go_dl_paused_notif);   // a paused job can also fail
        else if (reconnecting) state = ctx.getString(R.string.k2go_retrying);
        else state = ctx.getString(R.string.k2go_mod_phase_downloading);
        ProgressSpeaker.report(at, job, ctx.getString(name), state, percent, ended);
    }

    /** The first setup of the code host. */
    public static void forgejoSeed(@NonNull View at) {
        ForgejoSeedRepository repo = ForgejoSeedRepository.get();
        if (!repo.hasSession()) return;
        boolean ended = repo.isFailed() || repo.isComplete();
        ProgressSpeaker.report(at, "forgejo-seed", at.getContext().getString(R.string.k2go_forgejo_seed_title),
                at.getContext().getString(repo.isFailed() ? R.string.k2go_forgejo_seed_state_failed
                        : repo.isComplete() ? R.string.k2go_forgejo_seed_state_done
                        : R.string.k2go_forgejo_seed_state_active), -1, ended);
    }

    /**
     * The screen of one job stops. When it closes, the run can end and another start with nobody here
     * to report it, so the job is new again. The index of the setup goes on with the same job.
     */
    public static void screenStops(@NonNull androidx.fragment.app.Fragment screen, @NonNull String job) {
        if (screen.isRemoving() && !(screen.getActivity() instanceof SetupProgressActivity)) {
            ProgressSpeaker.ended(screen.getView(), job);
        }
    }

    private static int count(int[] status, int value) {
        int n = 0;
        for (int s : status) if (s == value) n++;
        return n;
    }
}
