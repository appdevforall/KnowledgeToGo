/*
 * ============================================================================
 * Name        : Preferences.java
 * Author      : AppDevForAll
 * Contributors: IIAB Project
 * Copyright   : Copyright (c) 2026 AppDevForAll
 *               Copyright (c) 2026 IIAB Project
 * Description : Stores whether the user wants the server watchdog on.
 * ============================================================================
 */

package org.appdevforall.k2go;

import android.content.Context;
import android.content.SharedPreferences;

public class Preferences {
    // The file name is old. Keep it: installed apps already store the watchdog choice in it.
    private static final String PREFS_NAME = "SocksPrefs";
    private static final String WATCHDOG_ENABLE = "WatchdogEnable";

    private final SharedPreferences prefs;

    public Preferences(Context context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public boolean getWatchdogEnable() {
        return prefs.getBoolean(WATCHDOG_ENABLE, false);
    }

    public void setWatchdogEnable(boolean enable) {
        prefs.edit().putBoolean(WATCHDOG_ENABLE, enable).commit();
    }
}
