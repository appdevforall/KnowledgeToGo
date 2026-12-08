/*
 * ============================================================================
 * Name        : ScreensaverBlocker.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. An Activity that can hold the screensaver back while it is busy with
 *               no touch (for example a full-screen video).
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.presentation;

public interface ScreensaverBlocker {

    /** True while this screen must not be covered by the screensaver. */
    boolean blocksScreensaver();
}
