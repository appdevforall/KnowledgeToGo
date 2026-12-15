/*
 * ============================================================================
 * Name        : ModuleWritePlaces.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The places where a module install writes, for the stall watch. Pure, unit-tested.
 *
 *               Ansible does not stream the output of a task, so during a long task the growth of
 *               these places is the only sign that the install works. A place that is missing here
 *               looks like a hang, and the watch kills a healthy install.
 *
 *               Add only places that stay quiet while no install runs (not /var/log: the services
 *               write there). A place that always grows hides a real hang.
 * ============================================================================
 */
package org.appdevforall.k2go.install.domain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Where a module install writes, relative to the rootfs. The box /tmp is on the host: not here. */
public final class ModuleWritePlaces {

    /** The tools that the roles share. Every module uses some of them. */
    private static final List<String> TOOLS = Collections.unmodifiableList(Arrays.asList(
            "root/.ansible/tmp",     // get_url downloads here and moves the file at the end (K2GO-592)
            "var/lib/apt",           // apt update
            "var/cache/apt",         // apt downloads
            "var/lib/dpkg",          // dpkg unpack and configure
            "root/.cache",           // pip downloads
            "root/.local",           // pipx environments
            "opt/iiab/downloads"));  // role downloads that do not use get_url

    private ModuleWritePlaces() {
    }

    public static List<String> of(String key) {
        List<String> places = new ArrayList<>(TOOLS);
        String own = own(key);
        if (own != null) places.add(own);
        return places;
    }

    /** The folder of the module itself, or null when the shared tools do all its long writes. */
    static String own(String key) {
        if (key == null) return null;
        switch (key) {
            case "calibreweb":  return "usr/local/calibre-web-py3";   // git clone and venv
            case "maps":        return "library/downloads/maps";      // aria2c logs a 60 s summary here
            case "matomo":      return "library/www/matomo";
            case "forgejo":     return "library/forgejo";
            case "code_addons": return "library/www/code-addons";     // mirror_addons.py
            case "code_assets": return "library/www/code-assets";     // mirror_code_assets.py
            default:            return null;
        }
    }
}
