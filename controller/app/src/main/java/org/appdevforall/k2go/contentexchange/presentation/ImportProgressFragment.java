/*
 * ============================================================================
 * Name        : ImportProgressFragment.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-427. Observes the ContentImportService session and renders the import progress
 *               (overall + current item: bar / percent / bytes / speed / ETA), then the settled state
 *               (done or partial) with Retry / Finish. Reads state only; all work is the foreground
 *               service's. Mirror of ExportProgressFragment.
 * ============================================================================
 */
package org.appdevforall.k2go.contentexchange.presentation;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.airbnb.lottie.LottieAnimationView;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.a11y.presentation.ProgressSpeaker;
import org.appdevforall.k2go.contentexchange.domain.ExportJob;
import org.appdevforall.k2go.util.ByteFormatter;
import org.appdevforall.k2go.util.Motion;

import java.util.Locale;

public class ImportProgressFragment extends Fragment {

    private TextView title;
    private TextView source;
    private TextView overallLabel;
    private LinearProgressIndicator overallBar;
    private TextView overallDetail;
    private TextView itemLabel;
    private LinearProgressIndicator itemBar;
    private TextView message;
    private Button cancel;
    private Button retry;
    private Button finish;
    private View animBox;
    private LottieAnimationView anim;
    private boolean reduceMotion;
    private View animLogoLeft;
    private View animGap;
    private View animEdge;
    private int loopRes;   // the loop currently loaded, 0 = none yet

    private final ImportSession session = ContentImportService.session();

    /** One-shot guard so a re-entrant render() does not schedule the back-pop twice. */
    private boolean leaving;

    /** Seconds before a fully successful run opens the Library (same pause as the Clone exit). */
    private static final int REDIRECT_SECS = 3;
    private TextView redirect;
    private TextView redirectCancel;
    private int redirectSecs = -1;          // -1 = no countdown running
    private boolean redirectCancelled;      // view-scoped: Cancel holds for this screen only
    private final Runnable redirectTick = this::onRedirectTick;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle s) {
        View root = inflater.inflate(R.layout.fragment_k2go_content_import, container, false);
        title = root.findViewById(R.id.k2go_cxi_title);
        source = root.findViewById(R.id.k2go_cxi_source);
        overallLabel = root.findViewById(R.id.k2go_cxi_overall_label);
        overallBar = root.findViewById(R.id.k2go_cxi_overall_bar);
        overallDetail = root.findViewById(R.id.k2go_cxi_overall_detail);
        itemLabel = root.findViewById(R.id.k2go_cxi_item_label);
        itemBar = root.findViewById(R.id.k2go_cxi_item_bar);
        message = root.findViewById(R.id.k2go_cxi_message);
        cancel = root.findViewById(R.id.k2go_cxi_cancel);
        retry = root.findViewById(R.id.k2go_cxi_retry);
        finish = root.findViewById(R.id.k2go_cxi_finish);
        redirect = root.findViewById(R.id.k2go_cxi_redirect);
        redirectCancel = root.findViewById(R.id.k2go_cxi_redirect_cancel);
        redirectCancel.setOnClickListener(v -> {
            redirectCancelled = true;
            stopRedirect();
            render();
        });

        // Transfer animation. Wi-Fi receive is phone to phone, so it shares the Clone loop (two logos); a
        // drive import plays the microSD loop, which draws the card on the left, so the left logo is hidden.
        // Reduce motion holds a single frame instead of looping; the screen never depends on movement.
        // The loop is picked in render(): the service may begin the session after this view exists.
        animBox = root.findViewById(R.id.k2go_cxi_anim_box);
        anim = root.findViewById(R.id.k2go_cxi_anim);
        animLogoLeft = root.findViewById(R.id.k2go_cxi_anim_logo_left);
        animGap = root.findViewById(R.id.k2go_cxi_anim_gap);
        animEdge = root.findViewById(R.id.k2go_cxi_anim_edge);
        reduceMotion = Motion.reduced(getContext());

        cancel.setOnClickListener(v -> ContentImportService.cancel(requireContext()));
        retry.setOnClickListener(v -> ContentImportService.retry(requireContext()));
        finish.setOnClickListener(v -> {
            ContentImportService.finishSession(requireContext());
            goBack();
        });
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        session.setListener(() -> {
            if (isAdded()) {
                render();
            }
        });
        render();
    }

    @Override
    public void onPause() {
        super.onPause();
        session.setListener(null);
        stopRedirect();   // render() on resume restarts it unless the user cancelled
        if (anim != null && anim.isAnimating()) {
            anim.pauseAnimation();
        }
    }

    private void render() {
        // A cleared / absent session means the run finished and was dismissed: leave this screen.
        if (!session.hasSession()) {
            goBack();
            return;
        }
        // A Wi-Fi receive reuses this import screen; title it "Receive content" so the receive flow does
        // not read "Import content" (K2GO-269 wording).
        title.setText(session.isNetwork() ? R.string.k2go_cx_receive_title : R.string.k2go_cx_import_title);
        source.setText(getString(R.string.k2go_cx_import_source_fmt, session.sourceLabel()));

        boolean running = session.isRunning();
        String error = session.errorMessage();

        overallBar.setIndeterminate(false);
        overallBar.setProgressCompat(session.overallPercent(), true);
        overallLabel.setText(getString(R.string.k2go_cx_export_overall_fmt, session.overallPercent()));
        overallDetail.setText(overallDetail());

        renderCurrentItem(running);
        renderSettled(running, error);

        cancel.setVisibility(running ? View.VISIBLE : View.GONE);
        boolean settled = !running;
        retry.setVisibility(settled && session.canRetry() ? View.VISIBLE : View.GONE);
        finish.setVisibility(settled ? View.VISIBLE : View.GONE);
        renderAnim(running);
    }

    /** Load the loop for this run's source once: Clone loop for Wi-Fi, microSD loop for a drive. */
    private void bindLoop() {
        boolean network = session.isNetwork();
        int res = network ? R.raw.k2go_clone_loop : R.raw.k2go_import_sd_loop;
        if (anim == null || res == loopRes) {
            return;
        }
        loopRes = res;
        animLogoLeft.setVisibility(network ? View.VISIBLE : View.INVISIBLE);   // INVISIBLE keeps the weight grid
        // The receiver logo sits where its loop puts the glow: 0.82 W (Clone loop) or 0.80 W (microSD loop).
        setWeight(animGap, network ? 280 : 260);
        setWeight(animEdge, network ? 0 : 20);
        anim.setAnimation(res);
        if (reduceMotion) {
            anim.setProgress(0.5f);
        } else {
            anim.setRepeatCount(com.airbnb.lottie.LottieDrawable.INFINITE);
        }
    }

    private static void setWeight(View v, float weight) {
        android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) v.getLayoutParams();
        lp.weight = weight;
        v.setLayoutParams(lp);
    }

    /** Show the transfer animation only while the transfer is in flight; play it unless motion is off. */
    private void renderAnim(boolean active) {
        bindLoop();
        if (animBox != null) {
            animBox.setVisibility(active ? View.VISIBLE : View.GONE);
        }
        if (anim == null) {
            return;
        }
        if (active && !reduceMotion) {
            if (!anim.isAnimating()) {
                anim.playAnimation();
            }
        } else if (anim.isAnimating()) {
            anim.pauseAnimation();
        }
    }

    private void renderCurrentItem(boolean running) {
        int i = session.index();
        if (running && i >= 0) {
            itemLabel.setVisibility(View.VISIBLE);
            itemBar.setVisibility(View.VISIBLE);
            itemLabel.setText(session.label(i));
            itemBar.setProgressCompat(session.currentItemPercent(), true);
        } else {
            itemLabel.setVisibility(View.GONE);
            itemBar.setVisibility(View.GONE);
        }
    }

    private void renderSettled(boolean running, String error) {
        if (running) {
            message.setVisibility(View.GONE);
            speak(null);
            renderRedirect(false);
            return;
        }
        int done = countDone();
        int total = session.itemCount();
        String text;
        if (error != null) {
            text = error;
        } else if (session.allDone()) {
            text = getString(R.string.k2go_cx_import_done_fmt, done);
        } else {
            text = getString(R.string.k2go_cx_import_partial_fmt, done, total);
        }
        boolean success = error == null && session.allDone();
        message.setText(text);
        message.setTextColor(androidx.core.content.ContextCompat.getColor(requireContext(),
                success ? R.color.k2go_leaf : R.color.k2go_ink));
        message.setVisibility(View.VISIBLE);
        speak(text);   // before the countdown, which waits for it
        renderRedirect(success && !redirectCancelled);
    }

    /** @param result the words of the end, or null while the import runs */
    private void speak(@Nullable String result) {
        ProgressSpeaker.report(overallBar, "import", title.getText(), result,
                result == null ? session.overallPercent() : -1, false);
    }

    /** On full success, count down to the Library; Cancel (or any non-success state) hides it. */
    private void renderRedirect(boolean active) {
        if (!active) {
            stopRedirect();
            redirect.setVisibility(View.GONE);
            redirectCancel.setVisibility(View.GONE);
            return;
        }
        if (redirectSecs < 0) {
            redirectSecs = REDIRECT_SECS;
            onRedirectTick();
        }
        redirectCancel.setVisibility(View.VISIBLE);
    }

    private void onRedirectTick() {
        View v = getView();
        if (v == null || !isAdded() || redirectSecs < 0) {
            return;
        }
        if (redirectSecs == 0) {
            redirectSecs = -1;
            openLibrary();
            return;
        }
        redirect.setText(getString(R.string.k2go_clone_exit_redirecting, redirectSecs));
        redirect.setVisibility(View.VISIBLE);
        redirectSecs--;
        v.postDelayed(redirectTick, 1000L + ProgressSpeaker.waitMs(v));   // the result is spoken first
    }

    private void stopRedirect() {
        View v = getView();
        if (v != null) {
            v.removeCallbacks(redirectTick);
        }
        redirectSecs = -1;
    }

    /** Close the run and land on the Library tab, clearing the Content Exchange screens above it. */
    private void openLibrary() {
        ContentImportService.finishSession(requireContext());
        startActivity(new android.content.Intent(requireContext(),
                org.appdevforall.k2go.redesign.LibraryActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(org.appdevforall.k2go.redesign.LibraryActivity.EXTRA_TAB, R.id.nav_library));
        requireActivity().finish();
    }

    private int countDone() {
        int c = 0;
        for (int i = 0; i < session.itemCount(); i++) {
            if (session.status(i) == ExportJob.DONE) {
                c++;
            }
        }
        return c;
    }

    private String overallDetail() {
        String bytes = ByteFormatter.humanBytes(session.copiedTotal())
                + " / " + ByteFormatter.humanBytes(session.plannedTotal());
        long speed = session.speed();
        long eta = session.etaSeconds();
        StringBuilder sb = new StringBuilder(bytes);
        if (speed > 0) {
            sb.append("  :  ").append(ByteFormatter.humanBytes(speed)).append("/s");
        }
        if (eta >= 0) {
            sb.append("  :  ").append(getString(R.string.k2go_cx_export_eta_fmt, formatEta(eta)));
        }
        return sb.toString();
    }

    private static String formatEta(long seconds) {
        long m = seconds / 60;
        long s = seconds % 60;
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    @Override
    public void onStop() {
        // Not when only the app goes to the back: then the end is news on the return.
        if (isRemoving()) ProgressSpeaker.forget(getView(), "import");
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        // The scheduled pop runs on the view's handler; if the view is gone it will not run, so clear
        // the guard here so it does not stay true across a view recreation.
        leaving = false;
        stopRedirect();
        super.onDestroyView();
    }

    /**
     * Leave this progress screen. The pop is deferred to the next main-loop tick and re-checked there.
     * render() runs from onResume() and from the session listener, which the FragmentManager can drive
     * from inside a transaction; the foreground service also begins the session on a later message, so
     * the first render can see no session yet. Deferring plus the enqueued popBackStack() (never a
     * synchronous onBackPressed) avoids "FragmentManager is already executing transactions" (K2GO-427),
     * and re-checking hasSession() on the tick keeps the screen if a run just started.
     */
    private void goBack() {
        if (leaving) {
            return;
        }
        View v = getView();
        if (v == null) {
            return;
        }
        leaving = true;
        v.post(() -> {
            if (!isAdded()) {
                return;
            }
            if (session.hasSession()) {
                leaving = false;   // a run exists now: stay, and let a later leave (Finish) reschedule
                return;
            }
            // Enqueued pop of this screen's own back-stack entry: deterministic and async-safe.
            getParentFragmentManager().popBackStack();
        });
    }
}
