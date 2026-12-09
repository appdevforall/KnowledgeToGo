/*
 * ============================================================================
 * Name        : ThemeSettingsViewModelFactory.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : App theme. Wires the Settings > Theme ViewModel by hand (no DI framework).
 * ============================================================================
 */
package org.appdevforall.k2go.apptheme.presentation;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import org.appdevforall.k2go.apptheme.data.AppThemePreference;

public final class ThemeSettingsViewModelFactory implements ViewModelProvider.Factory {

    private final Context appContext;

    public ThemeSettingsViewModelFactory(Context context) {
        this.appContext = context.getApplicationContext();
    }

    @NonNull
    @Override
    @SuppressWarnings("unchecked")
    public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
        if (modelClass.isAssignableFrom(ThemeSettingsViewModel.class)) {
            return (T) new ThemeSettingsViewModel(new AppThemePreference(appContext));
        }
        throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
    }
}
