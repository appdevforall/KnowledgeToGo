/*
 * ============================================================================
 * Name        : ScreensaverSettingsViewModelFactory.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. Wires the Settings section ViewModel by hand (no DI framework).
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.presentation;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import org.appdevforall.k2go.screensaver.data.ScreensaverPrefs;

public final class ScreensaverSettingsViewModelFactory implements ViewModelProvider.Factory {

    private final Context appContext;

    public ScreensaverSettingsViewModelFactory(Context context) {
        this.appContext = context.getApplicationContext();
    }

    @NonNull
    @Override
    @SuppressWarnings("unchecked")
    public <T extends ViewModel> T create(@NonNull Class<T> modelClass) {
        if (modelClass.isAssignableFrom(ScreensaverSettingsViewModel.class)) {
            return (T) new ScreensaverSettingsViewModel(new ScreensaverPrefs(appContext));
        }
        throw new IllegalArgumentException("Unknown ViewModel class: " + modelClass.getName());
    }
}
