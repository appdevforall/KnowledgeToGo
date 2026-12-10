/*
 * ============================================================================
 * Name        : FeedbackButtonRule.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Feedback. What to do with the feedback button on a screen that has one: add it,
 *               remove it, or keep it as it is, from the stored choice and the current screen.
 * ============================================================================
 */
package org.appdevforall.k2go.feedback.domain;

public final class FeedbackButtonRule {

    public enum Action { ADD, REMOVE, KEEP }

    private FeedbackButtonRule() {}

    /**
     * @param shown    the stored choice ({@link FeedbackButtonSettings#isShown()})
     * @param onScreen the button is on the screen now
     */
    public static Action action(boolean shown, boolean onScreen) {
        if (shown == onScreen) return Action.KEEP;
        return shown ? Action.ADD : Action.REMOVE;
    }
}
