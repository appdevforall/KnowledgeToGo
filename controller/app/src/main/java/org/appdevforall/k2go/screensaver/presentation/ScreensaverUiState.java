/*
 * ============================================================================
 * Name        : ScreensaverUiState.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. What the Settings section shows: on or off, and the idle time choice.
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.presentation;

public final class ScreensaverUiState {

    public final boolean enabled;
    /** The idle time choice in minutes, one of the IdlePolicy steps. */
    public final int minutes;

    public ScreensaverUiState(boolean enabled, int minutes) {
        this.enabled = enabled;
        this.minutes = minutes;
    }
}
