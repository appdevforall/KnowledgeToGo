package org.appdevforall.k2go.licenses.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Map;

import org.appdevforall.k2go.licenses.domain.Component;
import org.appdevforall.k2go.licenses.domain.Group;
import org.appdevforall.k2go.licenses.domain.LicenseCatalog;
import org.json.JSONException;
import org.junit.Test;

public class LicenseJsonTest {

    private static final String CATALOG = "{"
            + "\"libraries\":["
            + "{\"uniqueId\":\"androidx.core:core\",\"name\":\"Core\",\"artifactVersion\":\"1.13.0\","
            + "\"scm\":{\"url\":\"https://src\"},\"licenses\":[\"Apache-2.0\"]},"
            + "{\"uniqueId\":\"native:libproot.so\",\"name\":\"PRoot\",\"tag\":\"native\","
            + "\"description\":\"Copyright X\",\"licenses\":[\"GPL-2.0-or-later\"]}],"
            + "\"licenses\":{"
            + "\"Apache-2.0\":{\"hash\":\"Apache-2.0\",\"name\":\"Apache License 2.0\",\"url\":\"u\",\"content\":\"T\"}}}";

    @Test
    public void readsComponentsAndLicenses() throws JSONException {
        LicenseCatalog c = LicenseJson.catalog(CATALOG);
        assertEquals(2, c.components().size());
        Component core = c.components().get(0);
        assertEquals("1.13.0", core.version());
        assertEquals("https://src", core.sourceUrl());
        assertEquals(Group.APP, core.group());
        assertEquals(Arrays.asList("Apache-2.0"), core.licenseIds());
        Component proot = c.components().get(1);
        assertEquals(Group.NATIVE, proot.group());
        assertEquals("", proot.version());
        assertEquals("Copyright X", proot.description());
        assertEquals("T", c.licenses().get("Apache-2.0").text());
    }

    @Test
    public void aHashKeyShowsItsSpdxIdOrItsName() throws JSONException {
        String hash = "73252b46f36df25ef51a7994de439aea";
        assertEquals("MIT", LicenseJson.shownId(hash, new org.json.JSONObject("{\"spdxId\":\"MIT\",\"name\":\"N\"}")));
        assertEquals("N", LicenseJson.shownId(hash, new org.json.JSONObject("{\"spdxId\":null,\"name\":\"N\"}")));
        assertEquals("Apache-2.0", LicenseJson.shownId("Apache-2.0", new org.json.JSONObject("{\"name\":\"N\"}")));
    }

    @Test
    public void mapsEveryTag() {
        assertEquals(Group.SELF, LicenseJson.groupOf("self"));
        assertEquals(Group.LIBRARY, LicenseJson.groupOf("library"));
        assertEquals(Group.DATA, LicenseJson.groupOf("data"));
        assertEquals(Group.ASSETS, LicenseJson.groupOf("assets"));
        assertEquals(Group.APP, LicenseJson.groupOf(""));
        assertEquals(Group.APP, LicenseJson.groupOf("app"));
    }

    @Test(expected = JSONException.class)
    public void aFileThatIsNotACatalogFails() throws JSONException {
        LicenseJson.catalog("{\"libraries\":[]}");
    }

    @Test
    public void readsTheNativeVersionsOfOneAbi() throws JSONException {
        String m = "{\"binaries\":{\"arm64-v8a\":{\"libproot.so\":{\"version\":\"5.1\"}},"
                + "\"armeabi-v7a\":{\"libproot.so\":{\"version\":\"5.0\"}}}}";
        assertEquals("5.1", LicenseJson.nativeVersions(m, "arm64-v8a").get("libproot.so"));
        assertEquals("5.0", LicenseJson.nativeVersions(m, "armeabi-v7a").get("libproot.so"));
        Map<String, String> none = LicenseJson.nativeVersions(m, "x86");
        assertTrue(none.isEmpty());
    }
}
