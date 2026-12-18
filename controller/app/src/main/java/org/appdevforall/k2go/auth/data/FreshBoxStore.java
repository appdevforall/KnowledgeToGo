/*
 * ============================================================================
 * Name        : FreshBoxStore.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-671. Keeps the FreshBoxLedger in SharedPreferences "fresh_box_passwords", the
 *               one record of "random passwords still due on this box". Each write is synchronous: a
 *               process death right after it must not lose it.
 * ============================================================================
 */
package org.appdevforall.k2go.auth.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import org.appdevforall.k2go.auth.domain.FreshBoxLedger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class FreshBoxStore {
    private static final String PREFS = "fresh_box_passwords";
    private static final String DUE = "due";
    private static final String CONFIRMED = "confirmed";
    private static final String FAILED = "failed";
    private static final String MISMATCH = "mismatch";
    private static final String FAILED_STARTS = "failed_starts";
    private static final String PUBLISHED = "published";

    private final SharedPreferences prefs;

    public FreshBoxStore(@NonNull Context ctx) {
        prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @NonNull
    public FreshBoxLedger load() {
        return new FreshBoxLedger(list(DUE), list(CONFIRMED), list(FAILED), list(MISMATCH),
                counts(prefs.getString(FAILED_STARTS, "")), prefs.getBoolean(PUBLISHED, false));
    }

    public void save(@NonNull FreshBoxLedger l) {
        StringBuilder starts = new StringBuilder();
        for (Map.Entry<String, Integer> e : l.failedStarts().entrySet()) {
            if (starts.length() > 0) starts.append(',');
            starts.append(e.getKey()).append(':').append(e.getValue());
        }
        prefs.edit()
                .putString(DUE, TextUtils.join(",", l.due()))
                .putString(CONFIRMED, TextUtils.join(",", l.confirmed()))
                .putString(FAILED, TextUtils.join(",", l.failed()))
                .putString(MISMATCH, TextUtils.join(",", l.mismatch()))
                .putString(FAILED_STARTS, starts.toString())
                .putBoolean(PUBLISHED, l.published())
                .commit();
    }

    private List<String> list(String key) {
        String v = prefs.getString(key, "");
        return v == null || v.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(v.split(",")));
    }

    private static Map<String, Integer> counts(String v) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (v == null || v.isEmpty()) return out;
        for (String pair : v.split(",")) {
            int colon = pair.indexOf(':');
            if (colon <= 0) continue;
            try {
                out.put(pair.substring(0, colon), Integer.parseInt(pair.substring(colon + 1)));
            } catch (NumberFormatException ignored) {
                // A broken count counts as none: the service gets its full tries again.
            }
        }
        return out;
    }
}
