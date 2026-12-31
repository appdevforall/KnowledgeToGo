/*
 * ============================================================================
 * Name        : ContentDeleteProgressFragment.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-427. Observes the ContentDeleteService session and renders the delete progress
 *               (overall settled-count bar + the item in flight), then the settled state (done or
 *               partial) with the total space reclaimed and Retry / Finish. Reads state only; all
 *               work is the foreground service's.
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
import org.appdevforall.k2go.contentexchange.domain.DeleteJob;
import org.appdevforall.k2go.util.ByteFormatter;
import org.appdevforall.k2go.util.Motion;

public class ContentDeleteProgressFragment extends Fragment {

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

    private final DeleteSession session = ContentDeleteService.session();

    /** One-shot guard so a re-entrant render() does not schedule the back-pop twice. */
    private boolean leaving;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle s) {
        View root = inflater.inflate(R.layout.fragment_k2go_content_delete, container, false);
        overallLabel = root.findViewById(R.id.k2go_cxd_overall_label);
        overallBar = root.findViewById(R.id.k2go_cxd_overall_bar);
        overallDetail = root.findViewById(R.id.k2go_cxd_overall_detail);
        itemLabel = root.findViewById(R.id.k2go_cxd_item_label);
        itemBar = root.findViewById(R.id.k2go_cxd_item_bar);
        message = root.findViewById(R.id.k2go_cxd_message);
        cancel = root.findViewById(R.id.k2go_cxd_cancel);
        retry = root.findViewById(R.id.k2go_cxd_retry);
        finish = root.findViewById(R.id.k2go_cxd_finish);

        // Content -> shredder loop (K2GO-376). Reduce motion holds a single frame instead of looping.
        animBox = root.findViewById(R.id.k2go_cxd_anim_box);
        anim = root.findViewById(R.id.k2go_cxd_anim);
        reduceMotion = Motion.reduced(getContext());
        anim.setAnimation(R.raw.k2go_delete_shred_loop);
        if (reduceMotion) {
            anim.setProgress(0.5f);
        } else {
            anim.setRepeatCount(com.airbnb.lottie.LottieDrawable.INFINITE);
        }

        cancel.setOnClickListener(v -> ContentDeleteService.cancel(requireContext()));
        retry.setOnClickListener(v -> ContentDeleteService.retry(requireContext()));
        finish.setOnClickListener(v -> {
            ContentDeleteService.finishSession();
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
        if (anim.isAnimating()) {
            anim.pauseAnimation();
        }
    }

    private void render() {
        // A cleared / absent session means the run finished and was dismissed: leave this screen.
        if (!session.hasSession()) {
            goBack();
            return;
        }
        boolean running = session.isRunning();
        String error = session.errorMessage();

        overallBar.setProgressCompat(session.overallPercent(), true);
        overallLabel.setText(getString(R.string.k2go_cx_delete_overall_fmt, session.overallPercent()));
        overallDetail.setText(getString(R.string.k2go_cx_delete_reclaimed_fmt,
                ByteFormatter.humanBytes(session.freedTotal())));

        renderCurrentItem(running);
        renderSettled(running, error);
        ProgressSpeaker.report(overallBar, "delete", getString(R.string.k2go_cx_delete_title),
                running ? null : message.getText(), running ? session.overallPercent() : -1, false);

        cancel.setVisibility(running ? View.VISIBLE : View.GONE);
        boolean settled = !running;
        retry.setVisibility(settled && session.canRetry() ? View.VISIBLE : View.GONE);
        finish.setVisibility(settled ? View.VISIBLE : View.GONE);
        renderAnim(running);
    }

    /** Show the delete animation only while deleting; play it unless motion is off. */
    private void renderAnim(boolean active) {
        animBox.setVisibility(active ? View.VISIBLE : View.GONE);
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
        if (running && i >= 0 && session.status(i) == DeleteJob.ACTIVE) {
            itemLabel.setVisibility(View.VISIBLE);
            itemBar.setVisibility(View.VISIBLE);
            itemLabel.setText(session.label(i));
        } else {
            itemLabel.setVisibility(View.GONE);
            itemBar.setVisibility(View.GONE);
        }
    }

    private void renderSettled(boolean running, String error) {
        if (running) {
            message.setVisibility(View.GONE);
            return;
        }
        int done = session.doneCount();
        int total = session.itemCount();
        String text;
        if (error != null) {
            text = error;
        } else if (session.allDone()) {
            text = getString(R.string.k2go_cx_delete_done_fmt, done,
                    ByteFormatter.humanBytes(session.freedTotal()));
        } else {
            text = getString(R.string.k2go_cx_delete_partial_fmt, done, total);
        }
        message.setText(text);
        message.setVisibility(View.VISIBLE);
    }

    @Override
    public void onStop() {
        // Not when only the app goes to the back: then the end is news on the return.
        if (isRemoving()) ProgressSpeaker.forget(getView(), "delete");
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        // The scheduled pop runs on the view's handler; if the view is gone it will not run, so clear
        // the guard here so it does not stay true across a view recreation.
        leaving = false;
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
