/*
 * ============================================================================
 * Name        : DashNodeRequirement.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-430. Per-module minimum dash-node version. Pure data + lookup; the version compare
 *               and the box read live elsewhere (redesign.DashboardVersion), so this stays a plain,
 *               unit-testable registry with no Android or network dependency.
 *
 *               Forgejo needs the dashboard build that ships its repo status/refresh endpoints (1.3.7)
 *               and the forgejo-bin download job (1.6.5, K2GO-593): an older dash-node breaks the
 *               install, so installing Forgejo is HARD-blocked below that version. Code on the Go add-ons (K2GO-99)
 *               needs the dashboard build that ships the /addons/refresh endpoints (1.3.8), so the gallery
 *               can update, so it is HARD-blocked below that version too. Other modules have no hard minimum
 *               (a soft "update the dashboard" suggestion applies to all installs, handled in the gate).
 * ============================================================================
 */
package org.appdevforall.k2go.dependency.domain;

import androidx.annotation.Nullable;

public final class DashNodeRequirement {
    private DashNodeRequirement() {}

    /** K2GO-658: random passwords need the verified randomize answer (dash-node 1.6.9, K2GO-649). */
    public static final String RANDOM_PASSWORDS = "random_passwords";

    /** {major, minor, patch} minimum dash-node for {@code moduleKey}, or null when it has no hard minimum. */
    @Nullable
    public static int[] minFor(@Nullable String moduleKey) {
        // K2GO-593: 1.6.5 has the forgejo-bin job, which downloads the binary before the install.
        if ("forgejo".equals(moduleKey)) return new int[]{1, 6, 5};
        if ("code_addons".equals(moduleKey)) return new int[]{1, 3, 8};   // K2GO-99: needs /addons/refresh
        if (RANDOM_PASSWORDS.equals(moduleKey)) return new int[]{1, 6, 9};
        // K2GO-437: code_assets install (runrole) and browsing (WebView) do NOT use the dash-node
        // refresh endpoints; only the "Update build assets" action does, and it degrades gracefully
        // (a 404 -> "could not update") on an older dash-node. So installing/viewing is NOT gated on
        // the dash-node version.
        return null;
    }

    /** Human "x.y.z" label for the minimum, or null when there is none. */
    @Nullable
    public static String minLabel(@Nullable String moduleKey) {
        int[] m = minFor(moduleKey);
        return m == null ? null : m[0] + "." + m[1] + "." + m[2];
    }
}
