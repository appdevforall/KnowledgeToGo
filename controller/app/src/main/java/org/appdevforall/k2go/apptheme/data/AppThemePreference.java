/*
 * ============================================================================
 * Name        : AppThemePreference.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : App theme. Implements the ThemePreference port on AppThemeController, the one owner
 *               of the stored choice. It only maps ThemeMode to the AppCompat night mode.
 * ============================================================================
 */
package org.appdevforall.k2go.apptheme.data;

import android.content.Context;

import androidx.appcompat.app.AppCompatDelegate;

import org.appdevforall.k2go.apptheme.domain.ThemeMode;
import org.appdevforall.k2go.apptheme.domain.ThemePreference;

public final class AppThemePreference implements ThemePreference {

    private final Context appContext;

    public AppThemePreference(Context context) {
        appContext = context.getApplicationContext();
    }

    @Override
    public ThemeMode current() {
        return toMode(AppThemeController.current(appContext));
    }

    @Override
    public void apply(ThemeMode mode) {
        AppThemeController.apply(appContext, toNightMode(mode));
    }

    static ThemeMode toMode(int nightMode) {
        if (nightMode == AppCompatDelegate.MODE_NIGHT_NO) return ThemeMode.LIGHT;
        if (nightMode == AppCompatDelegate.MODE_NIGHT_YES) return ThemeMode.DARK;
        return ThemeMode.FOLLOW_SYSTEM;
    }

    static int toNightMode(ThemeMode mode) {
        switch (mode) {
            case LIGHT: return AppCompatDelegate.MODE_NIGHT_NO;
            case DARK: return AppCompatDelegate.MODE_NIGHT_YES;
            default: return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
    }
}
