/*
 * ============================================================================
 * Name        : LicenseJson.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. Reads the two JSON files of the licenses screen: the catalog that the
 *               AboutLibraries Gradle plugin writes (R.raw.aboutlibraries) and the binaries
 *               manifest (assets/ninja_manifest.json), which holds the native program versions.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.data;

import org.appdevforall.k2go.licenses.domain.Component;
import org.appdevforall.k2go.licenses.domain.Group;
import org.appdevforall.k2go.licenses.domain.License;
import org.appdevforall.k2go.licenses.domain.LicenseCatalog;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public final class LicenseJson {

    private LicenseJson() {}

    /** The catalog. Throws when the file is not a catalog. */
    public static LicenseCatalog catalog(String json) throws JSONException {
        JSONObject root = new JSONObject(json);
        Map<String, License> licenses = new HashMap<>();
        JSONObject lic = root.getJSONObject("licenses");
        for (Iterator<String> it = lic.keys(); it.hasNext(); ) {
            String key = it.next();
            JSONObject o = lic.getJSONObject(key);
            licenses.put(key, new License(shownId(key, o), o.optString("name"), o.optString("url"),
                    o.optString("content")));
        }
        List<Component> components = new ArrayList<>();
        JSONArray libs = root.getJSONArray("libraries");
        for (int i = 0; i < libs.length(); i++) {
            JSONObject o = libs.getJSONObject(i);
            JSONObject scm = o.optJSONObject("scm");
            components.add(new Component(
                    o.getString("uniqueId"),
                    o.optString("name"),
                    o.optString("artifactVersion"),
                    o.optString("description"),
                    o.optString("website"),
                    scm == null ? "" : scm.optString("url"),
                    groupOf(o.optString("tag")),
                    strings(o.optJSONArray("licenses"))));
        }
        return new LicenseCatalog(components, licenses);
    }

    /** File name -> version of each native program for one ABI. Empty when the ABI is not there. */
    public static Map<String, String> nativeVersions(String manifestJson, String abi) throws JSONException {
        JSONObject binaries = new JSONObject(manifestJson).getJSONObject("binaries").optJSONObject(abi);
        if (binaries == null) return Collections.emptyMap();
        Map<String, String> out = new HashMap<>();
        for (Iterator<String> it = binaries.keys(); it.hasNext(); ) {
            String file = it.next();
            JSONObject meta = binaries.optJSONObject(file);
            if (meta != null) out.put(file, meta.optString("version"));
        }
        return out;
    }

    /**
     * The id that the user sees. The plugin keys a license with no SPDX match by a hash of its
     * text; show its SPDX id (from config/licenses) or else its name, never the hash.
     */
    static String shownId(String key, JSONObject license) {
        String spdx = license.isNull("spdxId") ? "" : license.optString("spdxId");
        if (!spdx.isEmpty()) return spdx;
        if (key.matches("[0-9a-f]{32}")) {
            String name = license.optString("name");
            if (!name.isEmpty()) return name;
        }
        return key;
    }

    /** The tag of a hand-kept entry (controller/app/config/libraries). No tag: a Gradle library. */
    static Group groupOf(String tag) {
        if (tag == null) return Group.APP;
        switch (tag) {
            case "self":    return Group.SELF;
            case "native":  return Group.NATIVE;
            case "library": return Group.LIBRARY;
            case "data":    return Group.DATA;
            case "assets":  return Group.ASSETS;
            default:        return Group.APP;
        }
    }

    private static List<String> strings(JSONArray a) {
        List<String> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i);
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }
}
