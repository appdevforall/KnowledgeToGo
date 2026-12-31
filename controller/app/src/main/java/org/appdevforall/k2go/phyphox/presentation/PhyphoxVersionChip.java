/*
 * ============================================================================
 * Name        : PhyphoxVersionChip.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-668. The version chip of an installed phyphox in the module detail. The
 *               version comes from the box (ServedPhyphoxVersion), so the chip comes after the
 *               read; with no answer the screen shows no version chip.
 * ============================================================================
 */
package org.appdevforall.k2go.phyphox.presentation;

import android.view.ViewGroup;

import androidx.fragment.app.Fragment;

import org.appdevforall.k2go.phyphox.data.ServedPhyphoxVersion;
import org.appdevforall.k2go.redesign.K2GoChip;
import org.appdevforall.k2go.util.AppExecutors;

public final class PhyphoxVersionChip {

    private PhyphoxVersionChip() {}

    /** Adds "v<version>" after the size chip, at the same place as the other modules' version chip. */
    public static void bind(Fragment host, ViewGroup chips) {
        AppExecutors.get().io().execute(() -> {
            String ver = ServedPhyphoxVersion.read();
            if (ver == null) return;
            chips.post(() -> {
                if (!host.isAdded()) return;
                chips.addView(K2GoChip.create(host.requireContext(), "v" + ver),
                        Math.min(1, chips.getChildCount()));
            });
        });
    }
}
