/*
 * ============================================================================
 * Name        : LicenseLine.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. The "License: ..." line of a module or service detail screen. It reads
 *               the same catalog as Settings > About > Open-source licenses, so the two screens
 *               cannot show different licenses.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.presentation;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.licenses.domain.Component;
import org.appdevforall.k2go.licenses.domain.License;
import org.appdevforall.k2go.licenses.domain.LicenseException;
import org.appdevforall.k2go.util.AppExecutors;

import java.util.ArrayList;
import java.util.List;

public final class LicenseLine {

    /** The catalog id of the dashboard service (controller/app/config/libraries). */
    public static final String DASH_NODE = "library:dash-node";

    private LicenseLine() {}

    /** The catalog id of an installable module (its module key). */
    public static String module(String moduleKey) {
        return Component.MODULE_PREFIX + moduleKey;
    }

    /** Fills {@code line} off the main thread. No license in the catalog: the line stays hidden. */
    public static void bind(Fragment fragment, TextView line, String componentId) {
        line.setVisibility(View.GONE);
        final Context app = fragment.requireContext().getApplicationContext();
        AppExecutors.get().io().execute(() -> {
            final String ids = ids(app, componentId);
            line.post(() -> {
                if (!fragment.isAdded() || ids.isEmpty()) return;
                line.setText(fragment.getString(R.string.k2go_mod_license_fmt, ids));
                line.setVisibility(View.VISIBLE);
            });
        });
    }

    private static String ids(Context app, String componentId) {
        try {
            List<String> ids = new ArrayList<>();
            for (License l : LicensesViewModelFactory.useCase(app).componentLicenses(componentId)) {
                ids.add(l.id());
            }
            return TextUtils.join(", ", ids);
        } catch (LicenseException | RuntimeException e) {
            return "";
        }
    }
}
