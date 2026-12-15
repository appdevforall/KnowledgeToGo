package org.appdevforall.k2go.zimcatalog.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** The category rule against the real baked catalog (assets/kiwix_catalog.csv): only the chosen
 *  medical sources move to "medicine", and each one moves from the mirror directory we expect. */
public class ZimCategoryRuleCatalogTest {

    /** Source (creator column) -> its mirror directory, for every source that must move. */
    private static final Map<String, String> MOVED = new TreeMap<>();
    static {
        MOVED.put("mdwiki", "other");
        MOVED.put("wikem", "other");
        MOVED.put("zimgit-medicine", "other");
        MOVED.put("libretexts.org", "libretexts");
        MOVED.put("medlineplus.gov", "zimit");
        MOVED.put("nhs.uk", "zimit");
        MOVED.put("wwwnc.cdc.gov", "zimit");
        MOVED.put("wikipedia", "wikipedia");   // only the medicine selections, checked below
    }

    @Test public void onlyTheChosenMedicalSourcesMove() throws Exception {
        List<String> lines = Files.readAllLines(
                new File("src/main/assets/kiwix_catalog.csv").toPath(), StandardCharsets.UTF_8);
        Map<String, Integer> movedPerSource = new TreeMap<>();
        Set<String> medicineKeys = new HashSet<>();
        int rows = 0;
        for (String line : lines.subList(1, lines.size())) {
            String[] p = line.split(",", 7);
            if (p.length < 7) continue;
            rows++;
            String dir = p[0].trim(), creator = p[1].trim(), flavour = p[3].trim(), file = p[6].trim();
            String category = ZimCategoryRule.categoryOf(dir, file);
            if (!ZimCategoryRule.MEDICINE.equals(category)) {
                assertEquals(file, dir, category);
                continue;
            }
            assertTrue("unexpected source in medicine: " + file, MOVED.containsKey(creator));
            assertEquals("wrong mirror directory for " + file, MOVED.get(creator), dir);
            if ("wikipedia".equals(creator)) assertTrue(file, flavour.startsWith("medicine"));
            if ("libretexts.org".equals(creator)) assertEquals(file, "med", flavour);
            if ("nhs.uk".equals(creator)) assertEquals(file, "medicines", flavour);
            movedPerSource.merge(creator, 1, Integer::sum);
            // Today no two medicine files share language + creator + flavour (the catalog entry key).
            String entryKey = p[2].trim() + "|" + creator + "|" + flavour;
            assertTrue("two medicine files share the key " + entryKey, medicineKeys.add(entryKey));
        }
        assertTrue("catalog not read", rows > 1000);
        // A release build regenerates this CSV from the mirror, and a source can leave the mirror
        // (WikEM did in 2026-12). So require no source by name; require only that some files move.
        assertFalse("no file moved to medicine", movedPerSource.isEmpty());
    }
}
