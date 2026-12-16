/*
 * ============================================================================
 * Name        : DashNodeVersion.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-658. Pure compare of a dash-node version (x.y.z, any suffix ignored) with a minimum.
 *               One place for the rule; redesign.DashboardVersion.atLeast delegates here.
 * ============================================================================
 */
package org.appdevforall.k2go.dependency.domain;

import androidx.annotation.Nullable;

public final class DashNodeVersion {
    private DashNodeVersion() {}

    /** True when {@code version} has a numeric major part, so it is a version and not junk. */
    public static boolean isReadable(@Nullable String version) {
        if (version == null) return false;
        String first = version.split("[-+]", 2)[0].split("\\.")[0].trim();
        try { Integer.parseInt(first); return true; } catch (NumberFormatException e) { return false; }
    }

    /** True when {@code version} is at least {@code min} ({major, minor, patch}). A null or junk version
     *  is below any minimum, so callers default to the safe path. */
    public static boolean atLeast(@Nullable String version, int[] min) {
        if (version == null) return false;
        String[] p = version.split("[-+]", 2)[0].split("\\.");   // drop any "-beta" or "+build" suffix
        for (int i = 0; i < 3; i++) {
            int have = 0;
            if (i < p.length) { try { have = Integer.parseInt(p[i].trim()); } catch (NumberFormatException e) { have = 0; } }
            if (have != min[i]) return have > min[i];
        }
        return true;   // exactly equal
    }
}
