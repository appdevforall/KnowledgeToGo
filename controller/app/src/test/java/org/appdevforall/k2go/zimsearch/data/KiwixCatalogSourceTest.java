package org.appdevforall.k2go.zimsearch.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.appdevforall.k2go.redesign.KiwixCategories;
import org.appdevforall.k2go.zimsearch.domain.ZimFile;
import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

/** K2GO-546: the adapter reads every language and keeps the selection key parts. */
public class KiwixCatalogSourceTest {

    private static final KiwixCategories.Names NAMES = new KiwixCategories.Names(id -> "text " + id);

    @Test public void readsEveryLanguageOfEveryCategory() throws Exception {
        JSONObject wikiEn = new JSONObject().put("wikipedia\u0001chemistry_maxi",
                new JSONObject().put("creator", "wikipedia").put("flavour", "chemistry_maxi").put("size", 500L));
        JSONObject wikiEs = new JSONObject().put("wikipedia\u0001chemistry_maxi",
                new JSONObject().put("creator", "wikipedia").put("flavour", "chemistry_maxi").put("size", 300L));
        JSONObject other = new JSONObject().put("ecured\u0001all",
                new JSONObject().put("creator", "ecured").put("flavour", "all").put("size", 7L));
        JSONObject catalog = new JSONObject()
                .put("wikipedia", new JSONObject().put("en", wikiEn).put("es", wikiEs))
                .put("other", new JSONObject().put("es", other));

        List<ZimFile> files = new KiwixCatalogSource(catalog, NAMES).files();

        assertEquals(3, files.size());
        long total = 0;
        boolean ecured = false;
        for (ZimFile f : files) {
            total += f.bytes;
            if (f.selectionKey().equals("other|es|ecured\u0001all")) ecured = true;
        }
        assertEquals(807L, total);
        assertTrue(ecured);
    }

    @Test public void categoriesComeFromTheOneTable() {
        assertEquals(KiwixCategories.ALL.length, new KiwixCatalogSource(new JSONObject(), NAMES).categories().size());
    }

    @Test public void noCatalogGivesNoFiles() {
        assertTrue(new KiwixCatalogSource(null, NAMES).files().isEmpty());
    }
}
