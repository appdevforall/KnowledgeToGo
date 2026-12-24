/*
 * ============================================================================
 * Name        : ActionNotice.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-686. The one card for a message that asks the user to do something.
 * ============================================================================
 */
package org.appdevforall.k2go.ui.notice;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.appdevforall.k2go.R;

/**
 * Drives one {@code view_k2go_action_notice}: up to two messages, the first one with an optional button.
 * The card is always directly under the QR code of step 1, or under the main button on a screen with no
 * code. {@link NoticePlacement} has the rule that keeps its start in view; the bottom edge fades when it
 * cuts the card, as in the filter chips (K2GoFilterChip).
 */
public final class ActionNotice {

    private static final int FADE_DP = 34;
    /** Height of the card on the bottom edge while the code does not fit. */
    private static final int PEEK_DP = 72;
    /** The first line of the first message, with the padding above it. */
    private static final int MIN_SEEN_DP = 40;
    /** White margin of a QR image around its dark modules (@dimen/k2go_qr_size): it can be covered. */
    public static final int QR_MARGIN_DP = 30;

    private final BottomFadeScrollView scroll;
    private final View card, code, row1, line, action;
    @Nullable private final View steps;
    private final TextView text1, text2;
    private final int codeMarginDp;

    private boolean hideSteps;
    /** The card had its first placement and the user moved on: do not move it again. */
    private boolean settled;
    /** Last height of the circles, with their margin: they have none while they are hidden. */
    private int stepsHeight;

    /**
     * @param code         the QR code, or the main button, that the card is under
     * @param codeMarginDp empty margin inside [code] ({@link #QR_MARGIN_DP} for a QR code, else 0)
     * @param steps        the step circles above it, or null
     */
    public ActionNotice(BottomFadeScrollView scroll, View card, View code, int codeMarginDp,
                        @Nullable View steps, @Nullable Runnable onAction) {
        this.scroll = scroll;
        this.card = card;
        this.code = code;
        this.codeMarginDp = codeMarginDp;
        this.steps = steps;
        row1 = card.findViewById(R.id.notice_row1);
        line = card.findViewById(R.id.notice_line);
        text1 = card.findViewById(R.id.notice_text1);
        text2 = card.findViewById(R.id.notice_text2);
        action = card.findViewById(R.id.notice_action);
        action.setVisibility(onAction == null ? View.GONE : View.VISIBLE);
        if (onAction != null) action.setOnClickListener(v -> onAction.run());
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> scroll.post(this::place));
        scroll.onScroll(() -> { settle(); fade(); });
    }

    /** Show the messages; null hides one, and two nulls hide the card. The action belongs to [first]. */
    public void show(@Nullable CharSequence first, @Nullable CharSequence second) {
        row1.setVisibility(first == null ? View.GONE : View.VISIBLE);
        text1.setText(first);
        text2.setVisibility(second == null ? View.GONE : View.VISIBLE);
        text2.setText(second);
        line.setVisibility(first != null && second != null ? View.VISIBLE : View.GONE);
        boolean any = first != null || second != null;
        card.setVisibility(any ? View.VISIBLE : View.GONE);
        if (!any) {   // the next message gets its own first placement
            hideSteps = false;
            settled = false;
            card.animate().cancel();
            lower();
        }
        scroll.post(this::place);
    }

    /** Visibility for the step circles of this page: the host applies it when it draws them. */
    public int stepsVisibility() { return hideSteps ? View.GONE : View.VISIBLE; }

    private void place() {
        if (scroll.isLayoutRequested()) return;   // old positions: the layout listener calls again
        int view = scroll.getHeight();
        if (view == 0 || !card.isShown() || card.getHeight() == 0) { fade(); return; }
        boolean stepsShown = steps != null && steps.getVisibility() == View.VISIBLE;
        if (stepsShown && steps.getHeight() > 0) {
            stepsHeight = steps.getHeight() + ((ViewGroup.MarginLayoutParams) steps.getLayoutParams()).topMargin;
        }
        int back = stepsShown ? 0 : stepsHeight;   // the rule wants positions as if the circles show
        Rect c = inContent(code);
        int top = inContent(card).top + back;
        View firstText = row1.getVisibility() == View.VISIBLE ? text1 : text2;
        // The fade covers the bottom edge only while it cuts the card.
        int clear = Math.min(inContent(firstText).bottom + dp(FADE_DP), inContent(card).bottom);
        NoticePlacement p = NoticePlacement.of(view, stepsHeight, c.top + dp(codeMarginDp) + back,
                c.bottom - dp(codeMarginDp) + back, top, clear + back, dp(MIN_SEEN_DP));
        hideSteps = p.hideSteps;
        if (steps != null && steps.getVisibility() != stepsVisibility()) {
            steps.setVisibility(stepsVisibility());   // the new layout calls place() again
            return;
        }
        if (!settled && scroll.getScrollY() == 0) {
            if (p.peek) {
                card.setTranslationY(view - dp(PEEK_DP) - inContent(card).top);
                card.setElevation(dp(6));
                card.setOnClickListener(v -> settle());
            } else {
                lower();
                if (p.scrollBy > 0) scroll.scrollTo(0, p.scrollBy);
            }
        }
        fade();
    }

    /** The user scrolled or tapped the card: it goes to its place under the code, for good. */
    private void settle() {
        if (settled || !card.isShown()) return;
        settled = true;
        if (card.getTranslationY() == 0) return;
        card.setOnClickListener(null);
        card.setClickable(false);
        card.animate().translationY(0).setDuration(180)
                .setUpdateListener(a -> fade())
                .withEndAction(this::lower).start();
    }

    private void lower() {
        card.setTranslationY(0);
        card.setElevation(0);
        card.setOnClickListener(null);
        card.setClickable(false);
        fade();
    }

    /** Fade only when the bottom edge cuts the card, so the fade never touches a QR code. */
    private void fade() {
        int seen = 0;
        if (card.isShown()) {
            int top = inContent(card).top + Math.round(card.getTranslationY()) - scroll.getScrollY();
            seen = scroll.getHeight() - top;
            if (seen >= card.getHeight()) seen = 0;
        }
        scroll.setBottomFade(this, Math.max(0, Math.min(dp(FADE_DP), seen)));
    }

    /** Bounds in the scroll content, without the translation of the card. */
    private Rect inContent(View v) {
        Rect r = new Rect(0, 0, v.getWidth(), v.getHeight());
        scroll.offsetDescendantRectToMyCoords(v, r);
        return r;
    }

    private int dp(int v) { return Math.round(v * scroll.getResources().getDisplayMetrics().density); }
}
