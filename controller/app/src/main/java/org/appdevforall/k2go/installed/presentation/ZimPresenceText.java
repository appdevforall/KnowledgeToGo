/*
 * ============================================================================
 * Name        : ZimPresenceText.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-678. The words of a ZIM presence for the Get more rows:
 *               the state line and the month of a version.
 * ============================================================================
 */
package org.appdevforall.k2go.installed.presentation;

import android.content.Context;
import android.text.format.DateFormat;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.installed.domain.ZimPresence;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/** Shared by the category screen and the search results, so both rows say the same thing. */
public final class ZimPresenceText {

    private ZimPresenceText() {}

    /** The state line under a catalog row, or null when the row needs none. */
    public static String stateLine(Context ctx, ZimPresence p) {
        if (p == null) return null;
        switch (p.state()) {
            case ON_DEVICE: return ctx.getString(R.string.k2go_installed_on_device);
            case NEWER_ON_DEVICE: return ctx.getString(R.string.k2go_installed_newer_on_device);
            default: return null;
        }
    }

    /**
     * The month and year of a ZIM version ("2026-11" -> "November 2026"), in the order and words of
     * the phone language. The raw text when it is not a date.
     */
    public static String month(Context ctx, String version) {
        if (version == null || version.length() < 7) return version == null ? "" : version;
        try {
            int year = Integer.parseInt(version.substring(0, 4));
            int month = Integer.parseInt(version.substring(5, 7));
            Calendar c = Calendar.getInstance();
            c.clear();
            c.set(year, month - 1, 1);
            Locale locale = ctx.getResources().getConfiguration().getLocales().get(0);
            String pattern = DateFormat.getBestDateTimePattern(locale, "MMMMyyyy");
            return new SimpleDateFormat(pattern, locale).format(c.getTime());
        } catch (RuntimeException e) {
            return version;
        }
    }
}
