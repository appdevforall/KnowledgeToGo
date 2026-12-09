/*
 * ============================================================================
 * Name        : ScreensaverSettings.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. Port: the stored screensaver choices (on or off, idle time),
 *               read by the idle watcher and written by Settings > Theme.
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.domain;

/** The stored choices. The raw idle time goes through {@link IdlePolicy#effectiveTimeoutMs}. */
public interface ScreensaverSettings {

    boolean isEnabled();

    /** The stored idle time in milliseconds, or a value <= 0 when none is stored. */
    long storedTimeoutMs();

    void setEnabled(boolean enabled);

    void setTimeoutMs(long timeoutMs);

    /** {@code listener} runs on the main thread after a stored choice changes. One listener at a time. */
    void setOnChangeListener(Runnable listener);
}
