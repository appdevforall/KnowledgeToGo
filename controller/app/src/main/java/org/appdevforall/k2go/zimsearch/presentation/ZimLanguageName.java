/*
 * ============================================================================
 * Name        : ZimLanguageName.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-546. The name of a catalog language code, in that language.
 * ============================================================================
 */
package org.appdevforall.k2go.zimsearch.presentation;

import android.content.Context;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.redesign.KiwixCatalog;

import java.util.Locale;

/** "es" -> "Espanol" (with its accent), "mul" -> the "Multiple languages" string. One copy for all ZIM screens. */
public final class ZimLanguageName {
    private ZimLanguageName() {}

    public static String of(Context context, String code) {
        if (code == null || code.isEmpty()) return "";
        if (KiwixCatalog.MUL.equals(code)) return context.getString(R.string.k2go_zim_lang_mul);
        try {
            Locale l = new Locale(code);
            String n = l.getDisplayName(l);
            if (n == null || n.isEmpty()) n = code;
            return n.substring(0, 1).toUpperCase(l) + n.substring(1);
        } catch (Exception e) {
            return code;
        }
    }
}
