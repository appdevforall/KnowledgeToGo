/*
 * ============================================================================
 * Name        : NoticePlacement.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-686. The rule that puts the start of an action notice in view.
 * ============================================================================
 */
package org.appdevforall.k2go.ui.notice;

/**
 * Where the notice card goes when a step opens, so that the user sees it with no scroll. The card sits
 * under the QR code (or the main button) of the step. All values are pixels in the coordinates of the
 * scroll content, measured as if the step circles show: the result then does not depend on the current
 * layout, and hiding the circles cannot make the rule change its mind.
 */
final class NoticePlacement {

    /** The circles make room: without them the code is complete. */
    final boolean hideSteps;
    /** Scroll the content up by this much: the code stays complete and the start of the card shows. */
    final int scrollBy;
    /** The code does not fit in the view: the card shows its start on the bottom edge, over the code. */
    final boolean peek;

    private NoticePlacement(boolean hideSteps, int scrollBy, boolean peek) {
        this.hideSteps = hideSteps;
        this.scrollBy = scrollBy;
        this.peek = peek;
    }

    /**
     * @param view       height of the visible area
     * @param steps      height that the step circles use, 0 when the screen has none
     * @param codeTop    top of the code
     * @param codeBottom bottom of the code
     * @param cardTop    top of the notice card
     * @param textBottom bottom of the first message, with the space that keeps it out of the bottom fade
     * @param minSeen    height of the card that must show
     */
    static NoticePlacement of(int view, int steps, int codeTop, int codeBottom, int cardTop,
                              int textBottom, int minSeen) {
        boolean hide = steps > 0 && textBottom > view && codeBottom - steps <= view;
        int up = hide ? steps : 0;
        int missing = Math.max(0, cardTop - up + minSeen - view);
        int room = codeTop - up;   // a longer scroll cuts the code
        boolean codeStaysComplete = codeBottom - up <= view && missing <= room;
        if (!codeStaysComplete) return new NoticePlacement(hide, 0, missing > 0);
        int forText = Math.max(missing, textBottom - up - view);
        return new NoticePlacement(hide, Math.min(forText, room), false);
    }
}
