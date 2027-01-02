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
 *               install, so installing Forgejo is HARD-blocked below that version. The roles that K2Go adds to
 *               IIAB (code_addons, code_assets, phyphox) run from the box clone that dash-node 1.7.6 links
 *               (K2GO-668), so their install is HARD-blocked below that version too. Other modules have no hard minimum
 *               (a soft "update the dashboard" suggestion applies to all installs, handled in the gate).
 * ============================================================================
 */
package org.appdevforall.k2go.dependency.domain;

import androidx.annotation.Nullable;

public final class DashNodeRequirement {
    private DashNodeRequirement() {}

    /** K2GO-658: random passwords need the verified randomize answer (dash-node 1.6.9, K2GO-649). */
    public static final String RANDOM_PASSWORDS = "random_passwords";

    /** K2GO-682: "Update add-ons" on a running box. The key is the action, not the module install. */
    public static final String CODE_ADDONS_UPDATE = "code_addons_update";

    /** K2GO-682: "Update build assets" on a running box. */
    public static final String CODE_ASSETS_UPDATE = "code_assets_update";
    /** K2GO-668: "Update phyphox" on a running box. */
    public static final String PHYPHOX_UPDATE = "phyphox_update";

    /** K2GO-668: a dash-node update to the current main (1.7.6) links each role that K2Go adds to IIAB to its folder in the box
     *  clone (box fixup 06), so the install runs the role of the current dash-node, also on a box whose image
     *  does not have the role. Each install of such a role asks for this version first. */
    private static final int[] OWN_ROLE = {1, 7, 6};

    /** {major, minor, patch} minimum dash-node for {@code moduleKey}, or null when it has no hard minimum. */
    @Nullable
    public static int[] minFor(@Nullable String moduleKey) {
        // K2GO-593: 1.6.5 has the forgejo-bin job, which downloads the binary before the install.
        if ("forgejo".equals(moduleKey)) return new int[]{1, 6, 5};
        // K2GO-668: the roles that K2Go adds to IIAB run from the clone (K2GO-99 needed 1.3.8 for code_addons).
        if ("code_addons".equals(moduleKey) || "code_assets".equals(moduleKey) || "phyphox".equals(moduleKey)) {
            return OWN_ROLE.clone();
        }
        if (RANDOM_PASSWORDS.equals(moduleKey)) return new int[]{1, 6, 9};
        // K2GO-682: the update runs the mirror script of the box clone, and a dash-node update brings the
        // clone up to date. 1.6.10 (K2GO-657) mirrors the catalog that the page loads (below it the
        // add-ons gallery stays empty) and makes both kit mirrors fail on a bad result instead of a silent
        // partial copy.
        if (CODE_ADDONS_UPDATE.equals(moduleKey)) return new int[]{1, 6, 10};
        if (CODE_ASSETS_UPDATE.equals(moduleKey)) return new int[]{1, 6, 10};
        // K2GO-668: 1.7.4 has the dash-node job `phyphox`, which runs the fetch script of the role.
        // K2GO-682: 1.7.6 also updates the pinned documentation in the same job, so "Update phyphox"
        // on an older box updates dash-node first, then the APK and the documentation.
        if (PHYPHOX_UPDATE.equals(moduleKey)) return new int[]{1, 7, 6};
        return null;
    }

    /** Human "x.y.z" label for the minimum, or null when there is none. */
    @Nullable
    public static String minLabel(@Nullable String moduleKey) {
        int[] m = minFor(moduleKey);
        return m == null ? null : m[0] + "." + m[1] + "." + m[2];
    }
}
