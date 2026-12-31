/*
 * ============================================================================
 * Name        : ProgressSpeaker.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-690. Speaks the progress of long jobs to a screen reader.
 * ============================================================================
 */
package org.appdevforall.k2go.a11y.presentation;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.annotation.SuppressLint;
import android.content.Context;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.a11y.domain.ProgressMilestones;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One polite live region per window, one transparent pixel in its corner. The visible texts and
 * bars change many times per second, so they are not live regions; screens report their job here and
 * {@link ProgressMilestones} decides what is spoken. The memory of a job lives with the window: an
 * index and a detail screen of the same activity do not speak the same thing two times.
 */
@SuppressLint("ViewConstructor")   // made only in code
public final class ProgressSpeaker extends AppCompatTextView {

    /** Time for the screen reader to take one message before the next one replaces it. */
    private static final long HOLD_MS = 3_000L;
    /** A new window speaks its title first, up to 5 s late, and that drops an earlier message. */
    private static final long FIRST_HOLD_MS = 5_000L;

    private final Map<String, ProgressMilestones> jobs = new HashMap<>();
    /** Messages that wait, one per job: only the newest state of a job is worth speaking. */
    private final Map<String, String> waiting = new LinkedHashMap<>();
    private final Runnable nextMessage = this::showNext;
    /** A message is out, or the window is not ready for one. */
    private boolean holding = true;
    /** When the hold of the present message ends (elapsed real time). */
    private long holdUntil;

    private ProgressSpeaker(Context ctx) {
        super(ctx);
        setId(R.id.k2go_progress_speaker);
        // Not alpha 0: Android then reports the view as not visible to the user.
        setTextColor(ContextCompat.getColor(ctx, android.R.color.transparent));
        ViewCompat.setAccessibilityLiveRegion(this, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    /**
     * Report the present state of a job; call it at each redraw.
     *
     * @param anchor  any view of the window that shows the job
     * @param job     the identity of the job, the same on each screen that shows it
     * @param name    what runs, or null when the state says it
     * @param state   the state in words, with no number that changes; null for "it runs"
     * @param percent 0 to 100, or below 0 when not known
     * @param atRest  see {@link ProgressMilestones#next}
     */
    public static void report(@Nullable View anchor, @NonNull String job, @Nullable CharSequence name,
                              @Nullable CharSequence state, int percent, boolean atRest) {
        ProgressSpeaker s = of(anchor, true);
        if (s == null) return;
        ProgressMilestones m = s.jobs.get(job);
        if (m == null) s.jobs.put(job, m = new ProgressMilestones());
        String words = state == null ? "" : state.toString();
        ProgressMilestones.Say say = m.next(words, percent, atRest, SystemClock.elapsedRealtime());
        if (say == ProgressMilestones.Say.NOTHING || (atRest && words.isEmpty())) return;

        List<CharSequence> parts = new ArrayList<>();
        if (name != null && name.length() > 0) parts.add(name);
        boolean unsaid = s.waiting.containsKey(job);   // the message that this one replaces can hold the state
        if ((say == ProgressMilestones.Say.STATE || unsaid) && !words.isEmpty()) parts.add(words);
        if (percent > 0 && !atRest) parts.add(s.getContext().getString(R.string.dash_format_pct, percent));
        if (parts.isEmpty()) return;
        s.waiting.remove(job);   // to the end of the line
        s.waiting.put(job, android.text.TextUtils.join(", ", parts));
        if (!s.holding) s.showNext();
    }

    /** The job left the screen: its next run is news again, and a message that waits is old. */
    public static void forget(@Nullable View anchor, @NonNull String job) {
        ProgressSpeaker s = of(anchor, false);
        if (s == null) return;
        s.jobs.remove(job);
        s.waiting.remove(job);
    }

    /** The job ended: like {@link #forget}, but its last message is still spoken. */
    public static void ended(@Nullable View anchor, @NonNull String job) {
        ProgressSpeaker s = of(anchor, false);
        if (s == null) return;
        s.jobs.remove(job);
        String last = s.waiting.remove(job);
        if (last != null) s.waiting.put("ended " + job, last);   // out of the reach of a later forget
    }

    /** The time until the last waiting message is spoken; a screen that closes by itself waits for it. */
    public static long waitMs(@Nullable View anchor) {
        ProgressSpeaker s = of(anchor, false);
        if (s == null || s.waiting.isEmpty() || !screenReaderRuns(s.getContext())) return 0L;
        long first = s.getWindowVisibility() == VISIBLE
                ? Math.max(0L, s.holdUntil - SystemClock.elapsedRealtime()) : FIRST_HOLD_MS;   // on the return
        return first + (s.waiting.size() - 1) * HOLD_MS;
    }

    private void hold(long ms) {
        holding = true;
        holdUntil = SystemClock.elapsedRealtime() + ms;
        postDelayed(nextMessage, ms);
    }

    private void showNext() {
        Iterator<String> it = waiting.values().iterator();
        if (!it.hasNext()) {
            holding = false;
            setText("");   // an empty view is not a stop when the user explores the screen
            return;
        }
        String message = it.next();
        it.remove();
        setText(message);
        hold(HOLD_MS);
    }

    /** The messages wait while the window does not show (screen off, another app in front). */
    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        removeCallbacks(nextMessage);
        holding = true;
        if (visibility == VISIBLE) hold(FIRST_HOLD_MS);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(nextMessage);
        super.onDetachedFromWindow();
    }

    /** Password managers and automation apps are accessibility services too, but they speak nothing. */
    private static boolean screenReaderRuns(@NonNull Context ctx) {
        AccessibilityManager am = (AccessibilityManager) ctx.getSystemService(Context.ACCESSIBILITY_SERVICE);
        return am != null && am.isEnabled() && (am.isTouchExplorationEnabled()
                || !am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN
                        | AccessibilityServiceInfo.FEEDBACK_BRAILLE).isEmpty());
    }

    /** The speaker of the window of {@code anchor}, or null when there is none and nobody listens. */
    @Nullable
    private static ProgressSpeaker of(@Nullable View anchor, boolean create) {
        if (anchor == null) return null;
        View content = anchor.getRootView().findViewById(android.R.id.content);
        if (!(content instanceof FrameLayout)) return null;   // not in a window yet: the next redraw reports
        View found = content.findViewById(R.id.k2go_progress_speaker);
        if (found instanceof ProgressSpeaker) return (ProgressSpeaker) found;
        if (!create || !screenReaderRuns(anchor.getContext())) return null;
        ProgressSpeaker s = new ProgressSpeaker(anchor.getContext());
        ((FrameLayout) content).addView(s, new FrameLayout.LayoutParams(1, 1));
        return s;
    }
}
