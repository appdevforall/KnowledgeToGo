/*
 * ============================================================================
 * Name        : FeedbackButtonPrefs.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Feedback. The choice to show the feedback button, in its own SharedPreferences
 *               file. Settings > Send feedback writes it; with nothing stored the button is
 *               hidden.
 * ============================================================================
 */
package org.appdevforall.k2go.feedback.data;

import android.content.Context;
import android.content.SharedPreferences;

import org.appdevforall.k2go.feedback.domain.FeedbackButtonSettings;

public final class FeedbackButtonPrefs implements FeedbackButtonSettings {

    static final String FILE = "feedback_button";
    static final String KEY_SHOWN = "shown";

    private final SharedPreferences prefs;

    public FeedbackButtonPrefs(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    @Override
    public boolean isShown() {
        return prefs.getBoolean(KEY_SHOWN, SHOWN_BY_DEFAULT);
    }

    @Override
    public void setShown(boolean shown) {
        prefs.edit().putBoolean(KEY_SHOWN, shown).apply();
    }
}
