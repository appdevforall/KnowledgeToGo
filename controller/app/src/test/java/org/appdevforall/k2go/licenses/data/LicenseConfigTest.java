package org.appdevforall.k2go.licenses.data;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import org.appdevforall.k2go.ModuleRegistry;
import org.appdevforall.k2go.licenses.presentation.LicenseLine;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

/**
 * K2GO-605: keeps the hand-kept license entries (controller/app/config) complete. A new native
 * program, module, font or license id fails this test until it has its entry.
 */
public class LicenseConfigTest {

    private static final File LIBRARIES = new File("config/libraries");
    private static final File LICENSES = new File("config/licenses");

    private final Set<String> ids = new HashSet<>();
    private final Set<String> usedLicenses = new HashSet<>();

    @Before
    public void readEntries() throws Exception {
        File[] files = LIBRARIES.listFiles((d, n) -> n.endsWith(".json"));
        assertTrue("no entries in " + LIBRARIES.getAbsolutePath(), files != null && files.length > 0);
        for (File f : files) {
            JSONObject o = new JSONObject(read(f));
            ids.add(o.getString("uniqueId"));
            JSONArray lic = o.optJSONArray("licenses");
            for (int i = 0; lic != null && i < lic.length(); i++) usedLicenses.add(lic.getString(i));
        }
    }

    @Test
    public void everyNativeProgramInTheManifestHasAnEntry() throws Exception {
        JSONObject binaries = new JSONObject(read(new File("src/main/assets/ninja_manifest.json")))
                .getJSONObject("binaries");
        List<String> missing = new ArrayList<>();
        for (Iterator<String> abis = binaries.keys(); abis.hasNext(); ) {
            JSONObject files = binaries.getJSONObject(abis.next());
            for (Iterator<String> it = files.keys(); it.hasNext(); ) {
                String id = "native:" + it.next();
                if (!ids.contains(id) && !missing.contains(id)) missing.add(id);
            }
        }
        assertNone("native programs without a license entry", missing);
    }

    @Test
    public void everyModuleHasAnEntry() {
        List<String> missing = new ArrayList<>();
        for (String key : ModuleRegistry.validYamlKeys()) {
            if (!ids.contains("module:" + key)) missing.add("module:" + key);
        }
        assertNone("modules without a license entry", missing);
    }

    @Test
    public void theDashboardServiceHasAnEntry() {
        // The dashboard detail screen shows the license of this entry.
        assertTrue(LicenseLine.DASH_NODE, ids.contains(LicenseLine.DASH_NODE));
    }

    @Test
    public void everyFontHasAnEntry() {
        List<String> assets = new ArrayList<>();
        for (String id : ids) if (id.startsWith("assets:")) assets.add(id.substring("assets:".length()));
        List<String> missing = new ArrayList<>();
        File[] fonts = new File("src/main/res/font").listFiles((d, n) -> n.endsWith(".ttf") || n.endsWith(".otf"));
        for (File f : fonts == null ? new File[0] : fonts) {
            boolean found = false;
            for (String a : assets) if (f.getName().startsWith(a)) found = true;
            if (!found) missing.add(f.getName());
        }
        assertNone("fonts without an assets: entry (its id must start the file name)", missing);
    }

    @Test
    public void everyLicenseThatAnEntryUsesHasItsText() throws Exception {
        List<String> missing = new ArrayList<>();
        for (String id : usedLicenses) {
            File f = new File(LICENSES, id + ".json");
            if (!f.isFile() || new JSONObject(read(f)).optString("content").isEmpty()) missing.add(id);
        }
        assertNone("license ids without a text in config/licenses", missing);
    }

    @Test
    public void everyConfigFileIsAscii() throws IOException {
        List<String> bad = new ArrayList<>();
        for (File dir : new File[] {LIBRARIES, LICENSES}) {
            File[] files = dir.listFiles();
            for (File f : files == null ? new File[0] : files) {
                for (byte b : Files.readAllBytes(f.toPath())) {
                    if (b < 0) { bad.add(f.getName()); break; }
                }
            }
        }
        assertNone("files with non-ASCII bytes", bad);
    }

    private static void assertNone(String what, List<String> items) {
        if (!items.isEmpty()) fail(what + ": " + items);
    }

    private static String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }
}
