/*
 * ============================================================================
 * Name        : ScreensaverPrefs.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. The stored choices, in their own SharedPreferences file. Settings >
 *               Theme writes them; with nothing stored the defaults apply (on, 15 minutes).
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.data;

import android.content.Context;
import android.content.SharedPreferences;

import org.appdevforall.k2go.screensaver.domain.ScreensaverSettings;

public final class ScreensaverPrefs implements ScreensaverSettings {

    static final String FILE = "screensaver";
    static final String KEY_ENABLED = "enabled";
    static final String KEY_TIMEOUT_MS = "timeout_ms";

    private final SharedPreferences prefs;
    private SharedPreferences.OnSharedPreferenceChangeListener changeListener;

    public ScreensaverPrefs(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    @Override
    public boolean isEnabled() {
        return prefs.getBoolean(KEY_ENABLED, true);
    }

    @Override
    public long storedTimeoutMs() {
        return prefs.getLong(KEY_TIMEOUT_MS, 0L);
    }

    @Override
    public void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    @Override
    public void setTimeoutMs(long timeoutMs) {
        prefs.edit().putLong(KEY_TIMEOUT_MS, timeoutMs).apply();
    }

    @Override
    public void setOnChangeListener(Runnable listener) {
        if (changeListener != null) prefs.unregisterOnSharedPreferenceChangeListener(changeListener);
        // SharedPreferences keeps only a weak reference: this field keeps the listener alive.
        changeListener = listener == null ? null : (p, key) -> listener.run();
        if (changeListener != null) prefs.registerOnSharedPreferenceChangeListener(changeListener);
    }
}
