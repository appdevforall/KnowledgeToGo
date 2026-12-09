/*
 * ============================================================================
 * Name        : ScreensaverSettingsViewModel.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. State of the Settings section. It reads and writes the stored choices
 *               through the ScreensaverSettings port and keeps no copy of them.
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.presentation;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.appdevforall.k2go.screensaver.domain.IdlePolicy;
import org.appdevforall.k2go.screensaver.domain.ScreensaverSettings;

public final class ScreensaverSettingsViewModel extends ViewModel {

    private final ScreensaverSettings settings;
    private final MutableLiveData<ScreensaverUiState> state = new MutableLiveData<>();

    public ScreensaverSettingsViewModel(ScreensaverSettings settings) {
        this.settings = settings;
        publish();
    }

    public LiveData<ScreensaverUiState> state() {
        return state;
    }

    public void setEnabled(boolean enabled) {
        if (enabled == settings.isEnabled()) return;
        settings.setEnabled(enabled);
        publish();
    }

    public void setMinutes(int minutes) {
        long timeoutMs = IdlePolicy.timeoutMsForChoice(minutes);
        if (timeoutMs == IdlePolicy.effectiveTimeoutMs(settings.storedTimeoutMs())) return;
        settings.setTimeoutMs(timeoutMs);
        publish();
    }

    private void publish() {
        state.setValue(new ScreensaverUiState(settings.isEnabled(),
                IdlePolicy.choiceMinutes(settings.storedTimeoutMs())));
    }
}
