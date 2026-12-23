/*
 * ============================================================================
 * Name        : EllipsisAnimator.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-4842. Reusable animated "…" on a TextView's status line, so a long wait (server
 *               starting, indexing, booting) never looks frozen. Cycles 0..3 visible dots after a fixed
 *               base label at a steady cadence. The three dots are always in the text and only their
 *               color changes, so the line never re-wraps and nothing below it moves (K2GO-643).
 *               Main-thread only; one animator per TextView. Extracted so callers stop
 *               re-declaring the same Handler/Runnable/frames dance in every screen
 *               (LibraryActivity, SetupProgressActivity, …).
 * ============================================================================
 */
package org.appdevforall.k2go.util;

import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

public final class EllipsisAnimator {

    private static final long FRAME_MS = 450L;
    private static final String DOTS = "...";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView target;
    private String base;
    private int frame;
    private Runnable ticker;

    public EllipsisAnimator(TextView target) {
        this.target = target;
    }

    /** Start (or retarget) the animation with a base label. Trailing dots/ellipsis/space in {@code label}
     *  are stripped so we never double them. No-op if already animating the same base. Call on the main
     *  thread. */
    public void start(String label) {
        String b = baseOf(label);
        if (ticker != null && b.equals(base)) return;   // already animating this text
        stop();
        base = b;
        frame = 0;
        ticker = new Runnable() {
            @Override
            public void run() {
                if (target != null) target.setText(frameText());
                frame++;
                handler.postDelayed(this, FRAME_MS);
            }
        };
        handler.post(ticker);
    }

    /** Stop animating. Leaves the current text in place; safe to call repeatedly. */
    public void stop() {
        if (ticker != null) {
            handler.removeCallbacks(ticker);
            ticker = null;
            base = null;
        }
    }

    public boolean isRunning() {
        return ticker != null;
    }

    private CharSequence frameText() {
        SpannableString text = new SpannableString(textOf(base));
        int hiddenFrom = hiddenFrom(base, frame);
        if (hiddenFrom < text.length()) {
            int invisible = ContextCompat.getColor(target.getContext(), android.R.color.transparent);
            text.setSpan(new ForegroundColorSpan(invisible), hiddenFrom, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return text;
    }

    static String baseOf(String label) {
        return (label == null) ? "" : label.replaceAll("[\\s.\u2026]+$", "");
    }

    /** The text of every frame. It has no frame parameter: a different text can wrap differently. */
    static String textOf(String base) {
        return base + DOTS;
    }

    /** Index of the first hidden dot; the length of the text when all the dots show. */
    static int hiddenFrom(String base, int frame) {
        return base.length() + frame % (DOTS.length() + 1);
    }
}
