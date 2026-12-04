package org.appdevforall.k2go.licenses.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

public class GetLicensesUseCaseTest {

    private static final License APACHE = new License("Apache-2.0", "Apache License 2.0", "u", "text");
    private static final License MIT = new License("MIT", "MIT License", "", "text");
    private static final License LINK_ONLY = new License("ASDKL", "Android SDK License", "https://x", "");
    private static final License EMPTY = new License("c6dd", "Other", "", "");

    private static Component c(String id, String name, Group g, String... lic) {
        return new Component(id, name, "1.0", "", "", "", g, Arrays.asList(lic));
    }

    private static LicenseCatalog catalog(Component... cs) {
        Map<String, License> m = new HashMap<>();
        for (License l : Arrays.asList(APACHE, MIT, LINK_ONLY, EMPTY)) m.put(l.id(), l);
        return new LicenseCatalog(Arrays.asList(cs), m);
    }

    private static final LicenseRepository NO_VERSIONS = new FakeRepo(null, Collections.emptyMap());

    @Test
    public void sectionsFollowTheFixedOrderAndSkipEmptyGroups() {
        List<LicenseSection> s = GetLicensesUseCase.sections(catalog(
                c("data:osm", "OSM", Group.DATA, "MIT"),
                c("a:b", "Lib", Group.APP, "MIT"),
                c("self", "K2Go", Group.SELF, "MIT")), NO_VERSIONS, "1.2.0");
        assertEquals(3, s.size());
        assertEquals(Group.SELF, s.get(0).group());
        assertEquals(Group.APP, s.get(1).group());
        assertEquals(Group.DATA, s.get(2).group());
    }

    @Test
    public void entriesAreSortedByNameWithoutCase() {
        List<LicenseSection> s = GetLicensesUseCase.sections(catalog(
                c("x:1", "zlib", Group.APP, "MIT"),
                c("x:2", "Apache Commons", Group.APP, "MIT"),
                c("x:3", "aria2", Group.APP, "MIT")), NO_VERSIONS, null);
        List<LicenseEntry> e = s.get(0).entries();
        assertEquals("Apache Commons", e.get(0).component().name());
        assertEquals("aria2", e.get(1).component().name());
        assertEquals("zlib", e.get(2).component().name());
    }

    @Test
    public void aNativeProgramGetsTheVersionOfTheManifest() {
        Map<String, String> v = new HashMap<>();
        v.put("libproot.so", "5.1.107.102");
        List<LicenseSection> s = GetLicensesUseCase.sections(catalog(
                c("native:libproot.so", "PRoot", Group.NATIVE, "MIT"),
                c("native:libgone.so", "Gone", Group.NATIVE, "MIT")), new FakeRepo(null, v), null);
        assertEquals("", s.get(0).entries().get(0).component().version());
        assertEquals("5.1.107.102", s.get(0).entries().get(1).component().version());
    }

    @Test
    public void theAppItselfGetsTheAppVersion() {
        List<LicenseSection> s = GetLicensesUseCase.sections(catalog(
                c("org.appdevforall:k2go", "Knowledge to Go", Group.SELF, "MIT")), NO_VERSIONS, "v1.2.0-abc");
        assertEquals("v1.2.0-abc", s.get(0).entries().get(0).component().version());
    }

    @Test
    public void onlyReadableLicensesShowEachOneTime() {
        List<LicenseSection> s = GetLicensesUseCase.sections(catalog(
                c("x:1", "Lib", Group.APP, "Apache-2.0", "c6dd", "unknown-id", "Apache-2.0", "ASDKL")),
                NO_VERSIONS, null);
        assertEquals(Arrays.asList("Apache-2.0", "ASDKL"), s.get(0).entries().get(0).licenseIds());
    }

    @Test
    public void aComponentWithoutLicensesStillShows() {
        List<LicenseSection> s = GetLicensesUseCase.sections(catalog(
                c("library:debian", "Debian", Group.LIBRARY)), NO_VERSIONS, null);
        assertEquals(1, s.get(0).entries().size());
        assertTrue(s.get(0).entries().get(0).licenses().isEmpty());
    }

    @Test
    public void componentLicensesUseTheCatalogId() throws Exception {
        LicenseCatalog cat = catalog(c("module:kiwix", "Kiwix", Group.LIBRARY, "Apache-2.0", "MIT"));
        GetLicensesUseCase uc = new GetLicensesUseCase(new FakeRepo(cat, Collections.emptyMap()), null);
        assertEquals(2, uc.componentLicenses("module:kiwix").size());
        assertTrue(uc.componentLicenses("module:kolibri").isEmpty());
    }

    private static final class FakeRepo implements LicenseRepository {
        private final LicenseCatalog catalog;
        private final Map<String, String> versions;

        FakeRepo(LicenseCatalog catalog, Map<String, String> versions) {
            this.catalog = catalog;
            this.versions = versions;
        }

        @Override public LicenseCatalog load() { return catalog; }

        @Override public String nativeVersion(String fileName) {
            String v = versions.get(fileName);
            return v == null ? "" : v;
        }
    }
}
