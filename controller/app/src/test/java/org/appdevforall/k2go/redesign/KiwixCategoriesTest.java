package org.appdevforall.k2go.redesign;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

/** K2GO-693: every ZIM category shows its name and description in the app language. */
public class KiwixCategoriesTest {

    @Test
    public void eachCategoryHasAStringForItsDescriptionAndForAnyNameThatIsNotABrand() {
        KiwixCategories.Names names = new KiwixCategories.Names(id -> {
            assertNotEquals("a category without a string resource", 0, id);
            return "text " + id;
        });
        Set<String> keys = new HashSet<>();
        for (KiwixCategories.Category c : KiwixCategories.ALL) {
            assertTrue("two categories with the key " + c.key, keys.add(c.key));
            assertTrue(c.key, names.subtitle(c.key).startsWith("text "));
            assertTrue(c.key, c.brand != null ? names.title(c.key).equals(c.brand)
                    : names.title(c.key).startsWith("text "));
        }
    }

    @Test
    public void brandNamesStayAsTheyAre() {
        KiwixCategories.Names names = new KiwixCategories.Names(id -> "text " + id);
        assertEquals("Wikipedia", names.title("wikipedia"));
        assertEquals("Stack Exchange", names.title("stack_exchange"));
        assertEquals("freeCodeCamp", names.title("freecodecamp"));
    }

    @Test
    public void aKeyThatIsNotACategoryShowsTheKeyAndNoDescription() {
        KiwixCategories.Names names = new KiwixCategories.Names(id -> "text " + id);
        assertEquals("mystery", names.title("mystery"));
        assertEquals("", names.subtitle("mystery"));
    }

    /** Every language folder has the description of every category (also the generated ones). */
    @Test
    public void everyLanguageHasTheDescriptionOfEveryCategory() throws Exception {
        // "values" and the language folders ("values-es", "values-zh-rCN", "values-b+sr+Latn"), not
        // "values-night" or "values-v31".
        File[] folders = new File("src/main/res").listFiles((d, n) ->
                n.matches("values(-[a-z]{2,3}(-r[A-Z]{2})?|-b\\+[a-z]{2,3}(\\+[A-Za-z]+)*)?")
                        && new File(d, n + "/strings.xml").isFile());
        assertTrue(folders != null && folders.length > 30);
        for (File f : folders) {
            String xml = new String(Files.readAllBytes(new File(f, "strings.xml").toPath()),
                    StandardCharsets.UTF_8);
            for (KiwixCategories.Category c : KiwixCategories.ALL) {
                assertTrue(f.getName() + " has no description for " + c.key,
                        xml.contains("name=\"k2go_zim_cat_sub_" + c.key + "\""));
                if (c.brand == null) {
                    assertTrue(f.getName() + " has no name for " + c.key,
                            xml.contains("name=\"k2go_zim_cat_title_" + c.key + "\""));
                }
            }
        }
    }
}
