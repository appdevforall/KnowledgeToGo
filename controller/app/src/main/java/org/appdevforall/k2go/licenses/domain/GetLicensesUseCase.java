/*
 * ============================================================================
 * Name        : GetLicensesUseCase.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-605. The rules of the licenses screen: sections in a fixed order, entries
 *               sorted by name, the real version of each native program, and only licenses
 *               that the user can read.
 * ============================================================================
 */
package org.appdevforall.k2go.licenses.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class GetLicensesUseCase {

    private final LicenseRepository repository;
    private final String appVersion;

    /** {@code appVersion}: the version of this app, shown on the {@link Group#SELF} entry. */
    public GetLicensesUseCase(LicenseRepository repository, String appVersion) {
        this.repository = repository;
        this.appVersion = appVersion;
    }

    /** All sections. Blocking: call it off the main thread. */
    public List<LicenseSection> sections() throws LicenseException {
        return sections(repository.load(), repository, appVersion);
    }

    /** The licenses of one component (its catalog id), or an empty list. Blocking. */
    public List<License> componentLicenses(String componentId) throws LicenseException {
        return licensesOf(repository.load(), componentId);
    }

    static List<LicenseSection> sections(LicenseCatalog catalog, LicenseRepository versions,
                                         String appVersion) {
        Map<Group, List<LicenseEntry>> byGroup = new EnumMap<>(Group.class);
        for (Component c : catalog.components()) {
            Component shown = withVersion(c, versions, appVersion);
            List<LicenseEntry> list = byGroup.get(c.group());
            if (list == null) {
                list = new ArrayList<>();
                byGroup.put(c.group(), list);
            }
            list.add(new LicenseEntry(shown, readable(catalog, c.licenseIds())));
        }
        List<LicenseSection> out = new ArrayList<>();
        for (Group g : Group.values()) {
            List<LicenseEntry> list = byGroup.get(g);
            if (list == null || list.isEmpty()) continue;
            Collections.sort(list, (a, b) -> {
                int byName = a.component().name().toLowerCase(Locale.ROOT)
                        .compareTo(b.component().name().toLowerCase(Locale.ROOT));
                return byName != 0 ? byName : a.component().id().compareTo(b.component().id());
            });
            out.add(new LicenseSection(g, list));
        }
        return out;
    }

    static List<License> licensesOf(LicenseCatalog catalog, String componentId) {
        for (Component c : catalog.components()) {
            if (c.id().equals(componentId)) return readable(catalog, c.licenseIds());
        }
        return Collections.emptyList();
    }

    /** The version that the build cannot know: native programs and this app. */
    private static Component withVersion(Component c, LicenseRepository versions, String appVersion) {
        if (c.group() == Group.SELF && appVersion != null) return c.withVersion(appVersion);
        if (c.id().startsWith(Component.NATIVE_PREFIX)) {
            return c.withVersion(versions.nativeVersion(c.id().substring(Component.NATIVE_PREFIX.length())));
        }
        return c;
    }

    /** Known licenses with a text or a link, each one time, in the given order. */
    private static List<License> readable(LicenseCatalog catalog, List<String> ids) {
        Set<String> shown = new LinkedHashSet<>();
        List<License> out = new ArrayList<>();
        for (String id : ids) {
            License l = catalog.licenses().get(id);
            // Two keys can name the same license (a SPDX id and a hash of its text): show it one time.
            if (l != null && l.canShow() && shown.add(l.id())) out.add(l);
        }
        return out;
    }
}
