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
        places.addAll(own(key));
        return places;
    }

    /** False for a module that nobody added here: the watch can then kill a healthy install. */
    public static boolean knows(String key) {
        return !own(key).isEmpty() || "kiwix".equals(key) || "code".equals(key);   // short roles: the tools are enough
    }

    /**
     * True for an entry of the box /tmp that pip writes: its build folders ("pip-") and its downloads
     * ("tmp", the Python default). The services keep other files there, and those do not count.
     */
    public static boolean isInstallTmp(String name) {
        return name.startsWith("pip-") || name.startsWith("tmp");
    }

    /** The folders of the module itself. */
    private static List<String> own(String key) {
        if (key == null) return Collections.emptyList();
        switch (key) {
            case "calibreweb":  return Collections.singletonList("usr/local/calibre-web-py3");   // git clone and venv
            case "kolibri":     return Collections.singletonList("library/kolibri");   // provisiondevice creates the databases
            case "maps":        return Arrays.asList("library/downloads/maps",         // aria2c logs a 60 s summary here
                                                     "library/www/maps");              // the front end and its tiles
            case "matomo":      return Collections.singletonList("library/www/matomo");
            case "forgejo":     return Collections.singletonList("library/forgejo");
            // K2GO-682: mirror_addons.py builds the new tree in the ".new" stage, then swaps it in.
            case "code_addons": return Arrays.asList("library/www/code-addons.new", "library/www/code-addons");
            // K2GO-682: mirror_code_assets.py builds the new tree in the ".new" stage, then swaps it in.
            case "code_assets": return Arrays.asList("library/www/code-assets.new", "library/www/code-assets");
            case "phyphox":     return Collections.singletonList("library/www/phyphox");       // fetch_phyphox.py
            default:            return Collections.emptyList();
        }
    }
}
