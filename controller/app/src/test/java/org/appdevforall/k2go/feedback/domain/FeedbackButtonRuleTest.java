package org.appdevforall.k2go.feedback.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

public class FeedbackButtonRuleTest {

    @Test
    public void shownAndAbsentAddsTheButton() {
        assertEquals(FeedbackButtonRule.Action.ADD, FeedbackButtonRule.action(true, false));
    }

    @Test
    public void hiddenAndPresentRemovesTheButton() {
        assertEquals(FeedbackButtonRule.Action.REMOVE, FeedbackButtonRule.action(false, true));
    }

    @Test
    public void shownAndPresentKeepsTheButton() {
        assertEquals(FeedbackButtonRule.Action.KEEP, FeedbackButtonRule.action(true, true));
    }

    @Test
    public void hiddenAndAbsentAddsNothing() {
        assertEquals(FeedbackButtonRule.Action.KEEP, FeedbackButtonRule.action(false, false));
    }

    @Test
    public void theButtonIsHiddenByDefault() {
        assertFalse(FeedbackButtonSettings.SHOWN_BY_DEFAULT);
    }
}
