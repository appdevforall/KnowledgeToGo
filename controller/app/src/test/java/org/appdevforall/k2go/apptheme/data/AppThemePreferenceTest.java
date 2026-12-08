package org.appdevforall.k2go.apptheme.data;

import static org.junit.Assert.assertEquals;

import androidx.appcompat.app.AppCompatDelegate;

import org.appdevforall.k2go.apptheme.domain.ThemeMode;
import org.junit.Test;

public class AppThemePreferenceTest {

    @Test
    public void eachModeMapsToItsNightModeAndBack() {
        for (ThemeMode mode : ThemeMode.values()) {
            assertEquals(mode, AppThemePreference.toMode(AppThemePreference.toNightMode(mode)));
        }
    }

    @Test
    public void settingsOrderMatchesTheControllerOrder() {
        ThemeMode[] modes = ThemeMode.values();
        assertEquals(AppThemeController.MODES.length, modes.length);
        for (int i = 0; i < modes.length; i++) {
            assertEquals(AppThemeController.MODES[i], AppThemePreference.toNightMode(modes[i]));
        }
    }

    @Test
    public void unknownNightModeFollowsTheSystem() {
        assertEquals(ThemeMode.FOLLOW_SYSTEM, AppThemePreference.toMode(AppCompatDelegate.MODE_NIGHT_AUTO_BATTERY));
    }
}
