/*
 * ============================================================================
 * Name        : OldLanguageCodeMigration.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-693. Moves a stored old language code ("no") to the app code ("nb").
 * ============================================================================
 */
package org.appdevforall.k2go.applang.data;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.applang.domain.LanguageCodes;

/**
 * App versions before K2GO-693 stored Norwegian as {@code no} and Serbian as {@code sr}; the app
 * now ships {@code nb} and {@code sr-Cyrl} (some phones complete a bare {@code sr} as Latin).
 * This moves each stored language value to its app code: the app locale (AppCompat, which on
 * Android 13+ reads and writes the per-app language of the system), the content choice and the
 * resolved content code. It keeps no flag: it reads the stored values at each start and writes
 * only an old code, so after the first start it changes nothing.
 */
public final class OldLanguageCodeMigration {

    private static final String TAG = "LangMigration";
    private static final String PREF_CONTENT_TAG = "content_lang_tag";        // SettingsSubFragment
    private static final String PREF_CONTENT_CODE = "selected_lang_minimal";

    private OldLanguageCodeMigration() {
    }

    /** Call from {@code Application.onCreate}. */
    public static void install(Application app) {
        migratePrefs(app);
        // Before Android 13, AppCompat loads the stored app locale only when the first activity
        // starts: read it there.
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity a, Bundle b) {
                app.unregisterActivityLifecycleCallbacks(this);
                // Posted: a locale change recreates the activity, so do it after its onCreate.
                new Handler(Looper.getMainLooper()).post(OldLanguageCodeMigration::migrateAppLocale);
            }
            @Override public void onActivityStarted(Activity a) { }
            @Override public void onActivityResumed(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivityStopped(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }

    private static void migrateAppLocale() {
        String tag = AppLocaleController.currentTag();
        String app = LanguageCodes.appTag(tag);
        if (!app.equals(tag)) {
            Log.i(TAG, "app language " + tag + " -> " + app);
            AppLocaleController.apply(app);
        }
    }

    private static void migratePrefs(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(
                ctx.getString(R.string.pref_file_internal), Context.MODE_PRIVATE);
        String tag = p.getString(PREF_CONTENT_TAG, "");
        String code = p.getString(PREF_CONTENT_CODE, null);
        SharedPreferences.Editor e = p.edit();
        boolean changed = false;
        if (tag != null && !tag.isEmpty() && !LanguageCodes.appTag(tag).equals(tag)) {
            e.putString(PREF_CONTENT_TAG, LanguageCodes.appTag(tag));
            changed = true;
        }
        if (code != null && !code.isEmpty() && !LanguageCodes.catalog(code).equals(code)) {
            e.putString(PREF_CONTENT_CODE, LanguageCodes.catalog(code));
            changed = true;
        }
        if (changed) {
            Log.i(TAG, "content language " + tag + "/" + code + " moved to the app codes");
            e.apply();
        }
    }
}
