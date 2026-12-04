/*
 * ============================================================================
 * Name        : Group.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. The sections of the licenses screen, in the order they show.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.domain;

public enum Group {
    /** Knowledge to Go itself. */
    SELF,
    /** Libraries and source code in the APK. */
    APP,
    /** Native programs in the APK that the app runs. */
    NATIVE,
    /** Software that the app installs in the library (the box). */
    LIBRARY,
    /** Content and map data that the library serves. */
    DATA,
    /** Fonts, icons and certificates in the APK. */
    ASSETS
}
