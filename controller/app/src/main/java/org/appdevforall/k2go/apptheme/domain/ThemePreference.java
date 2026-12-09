/*
 * ============================================================================
 * Name        : ThemePreference.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : App theme. Port: the stored colour theme choice, read and applied by Settings > Theme.
 * ============================================================================
 */
package org.appdevforall.k2go.apptheme.domain;

public interface ThemePreference {

    ThemeMode current();

    /** Stores the choice and applies it to the running screens (they can recreate). */
    void apply(ThemeMode mode);
}
