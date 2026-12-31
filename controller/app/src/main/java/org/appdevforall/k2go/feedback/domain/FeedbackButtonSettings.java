/*
 * ============================================================================
 * Name        : FeedbackButtonSettings.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Feedback. Port: the stored choice to show or hide the feedback button, read by
 *               FeedbackFab and written by Settings > Send feedback.
 * ============================================================================
 */
package org.appdevforall.k2go.feedback.domain;

public interface FeedbackButtonSettings {

    /** The button is hidden until the user turns it on (K2GO-697). */
    boolean SHOWN_BY_DEFAULT = false;

    boolean isShown();

    void setShown(boolean shown);
}
