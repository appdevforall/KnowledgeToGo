/*
 * ============================================================================
 * Name        : ThemeSettingsViewModel.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : App theme. State of the colour theme choice in Settings > Theme. It reads and applies
 *               the choice through the ThemePreference port and keeps no copy of it.
 * ============================================================================
 */
package org.appdevforall.k2go.apptheme.presentation;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.appdevforall.k2go.apptheme.domain.ThemeMode;
import org.appdevforall.k2go.apptheme.domain.ThemePreference;

public final class ThemeSettingsViewModel extends ViewModel {

    private final ThemePreference preference;
    private final MutableLiveData<ThemeMode> mode = new MutableLiveData<>();

    public ThemeSettingsViewModel(ThemePreference preference) {
        this.preference = preference;
        mode.setValue(preference.current());
    }

    public LiveData<ThemeMode> mode() {
        return mode;
    }

    public void choose(ThemeMode chosen) {
        if (chosen == preference.current()) return;
        preference.apply(chosen);
        mode.setValue(preference.current());
    }
}
