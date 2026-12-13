package org.appdevforall.k2go.zimsearch.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** K2GO-546: the one ZIM search rule, on a plain JVM. */
public class SearchZimCatalogUseCaseTest {

    private static final List<ZimCategory> CATEGORIES = Arrays.asList(
            new ZimCategory("wikipedia", "Wikipedia", "Encyclopedia"),
            new ZimCategory("stack_exchange", "Stack Exchange", "Q&A"),
            new ZimCategory("other", "Other", "Mixed collections"),
            new ZimCategory("psiram", "Psiram", "Skeptic wiki"),
            new ZimCategory("quimica", "Qu\u00EDmica", "Ciencia"));

    private static final List<ZimFile> FILES = Arrays.asList(
            new ZimFile("wikipedia", "en", "w1", "wikipedia", "ray-charles_mini", 760_832L),
            new ZimFile("wikipedia", "en", "w2", "wikipedia", "ray-charles_maxi", 3_040_870L),
            new ZimFile("wikipedia", "es", "w3", "wikipedia", "chemistry_maxi", 173_015_040L),
            new ZimFile("wikipedia", "en", "w4", "wikipedia", "chemistry_maxi", 500_000_000L),
            new ZimFile("wikipedia", "en", "w5", "wikipedia", "climate-change_nopic", 87_031_808L),
            new ZimFile("stack_exchange", "en", "s1", "bicycles.stackexchange.com", "all", 489_684_992L),
            new ZimFile("other", "es", "o1", "ecured", "all", 3_328_599_654L),
            new ZimFile("quimica", "es", "q1", "quimica", "all", 1L));

    private static SearchZimCatalogUseCase useCase() {
        return new SearchZimCatalogUseCase(new ZimCatalogSource() {
            @Override public List<ZimCategory> categories() { return CATEGORIES; }
            @Override public List<ZimFile> files() { return FILES; }
        });
    }

    private static List<String> keys(List<ZimFile> files) {
        List<String> out = new ArrayList<>();
        for (ZimFile f : files) out.add(f.selectionKey());
        return out;
    }

    private static List<String> catKeys(List<ZimCategory> cats) {
        List<String> out = new ArrayList<>();
        for (ZimCategory c : cats) out.add(c.key);
        return out;
    }

    @Test public void blankQueryGivesNothing() {
        assertTrue(useCase().search("   ", null, null, 50).isEmpty());
        assertTrue(useCase().search(null, null, null, 50).isEmpty());
    }

    @Test public void findsAFileFromTheCategoriesScreenRule() {
        // Before K2GO-546 the first screen matched category names only: "ray charles" found nothing.
        ZimSearchResult r = useCase().search("ray charles", null, null, 50);
        assertEquals(Arrays.asList("wikipedia|en|w1", "wikipedia|en|w2"), keys(r.files));
        assertTrue(r.categories.isEmpty());
    }

    @Test public void wordsMatchInAnyOrderAndAnyCase() {
        assertEquals(2, useCase().search("Charles RAY", null, null, 50).totalFiles);
        assertEquals(1, useCase().search("charles maxi", null, null, 50).totalFiles);
    }

    @Test public void findsAFileOfAnotherCategory() {
        // Before K2GO-546 the Wikipedia screen could not find "ecured" (category Other).
        ZimSearchResult r = useCase().search("ecured", null, null, 50);
        assertEquals(Arrays.asList("other|es|o1"), keys(r.files));
    }

    @Test public void findsCategoriesAndTheirFiles() {
        ZimSearchResult r = useCase().search("stack", null, null, 50);
        assertEquals(Arrays.asList("stack_exchange"), catKeys(r.categories));
        assertEquals(Arrays.asList("stack_exchange|en|s1"), keys(r.files));
    }

    @Test public void categoryTitleNarrowsFiles() {
        assertEquals(Arrays.asList("wikipedia|es|w3", "wikipedia|en|w4"),
                keys(useCase().search("wikipedia chemistry", null, null, 50).files));
    }

    @Test public void separatorsAndAccentsDoNotCount() {
        assertEquals(1, useCase().search("climate_change", null, null, 50).totalFiles);
        assertEquals(1, useCase().search("climate change", null, null, 50).totalFiles);
        assertEquals(Arrays.asList("quimica"), catKeys(useCase().search("quimica", null, null, 50).categories));
        assertEquals(Arrays.asList("quimica"), catKeys(useCase().search("QU\u00CDMICA", null, null, 50).categories));
    }

    @Test public void allLanguagesByDefaultAndOneWithTheFilter() {
        assertEquals(2, useCase().search("chemistry", null, null, 50).totalFiles);
        assertEquals(Arrays.asList("wikipedia|es|w3"), keys(useCase().search("chemistry", "es", null, 50).files));
    }

    @Test public void theFilterHidesCategoriesWithNoFileInThatLanguage() {
        assertEquals(Arrays.asList("stack_exchange"), catKeys(useCase().search("stack", null, null, 50).categories));
        assertTrue(useCase().search("stack", "es", null, 50).categories.isEmpty());
    }

    @Test public void aCategoryWithNoFilesNeverShows() {
        assertTrue(useCase().search("psiram", null, null, 50).categories.isEmpty());
    }

    @Test public void theUsersLanguageComesFirst() {
        assertEquals(Arrays.asList("wikipedia|en|w4", "wikipedia|es|w3"),
                keys(useCase().search("chemistry", null, "en", 50).files));
        assertEquals(Arrays.asList("wikipedia|es|w3", "wikipedia|en|w4"),
                keys(useCase().search("chemistry", null, "es", 50).files));
    }

    @Test public void limitCutsTheListButCountsAll() {
        ZimSearchResult r = useCase().search("wikipedia", null, null, 2);
        assertEquals(2, r.files.size());
        assertEquals(5, r.totalFiles);
        assertTrue(r.hasMoreFiles());
        assertFalse(useCase().search("wikipedia", null, null, 5).hasMoreFiles());
    }

    @Test public void categoriesWithMoreFilesComeFirst() {
        ZimSearchResult r = useCase().search("e", null, null, 50);
        assertEquals("wikipedia", r.categories.get(0).key);
    }
}
