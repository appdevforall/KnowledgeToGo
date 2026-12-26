package org.appdevforall.k2go.redesign;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.appdevforall.k2go.R;
import org.junit.Test;

/**
 * Unit tests for {@link ZimItemLabel} — the naming rules that came out of
 * {@code ZimPreparingFragment} when ADFA-5074 moved the session start into the door.
 *
 * <p>Worth pinning because the labels are now computed once, handed to
 * {@code ZimDownloadService} and displayed much later by a different screen: a wrong label is
 * not visible at the moment it is made, only in a checklist the user reads afterwards.
 */
public class ZimItemLabelTest {

    private static final KiwixCategories.Names NAMES = new KiwixCategories.Names(
            id -> id == R.string.k2go_zim_cat_title_medicine ? "Medicine" : "text " + id);

    @Test
    public void aKnownProjectUsesItsDisplayTitleRatherThanItsKey() {
        // "stack_exchange" is a mirror directory name; the user should never see it.
        String label = ZimItemLabel.of(NAMES, "stack_exchange", "Ask Ubuntu", "nopic");
        assertTrue(label, label.startsWith("Stack Exchange · "));
        assertTrue(label, label.contains("Ask Ubuntu"));
    }

    @Test
    public void anUnknownProjectFallsBackToItsKeyRatherThanToNothing() {
        assertEquals("mystery · Someone", ZimItemLabel.of(NAMES, "mystery", "Someone", "all"));
    }

    // ---- the redundancy rules ------------------------------------------------

    @Test
    public void aCreatorThatRepeatsTheProjectIsDroppedInFavourOfTheFlavour() {
        // "Wikipedia · wikipedia · maxi" says the same thing twice.
        assertEquals("Wikipedia · maxi", ZimItemLabel.of(NAMES, "wikipedia", "wikipedia", "maxi"));
        assertEquals("Wikipedia · maxi", ZimItemLabel.of(NAMES, "wikipedia", "Wikipedia", "maxi"));
    }

    @Test
    public void aCreatorThatMerelyStartsWithTheProjectCountsAsRepeatingIt() {
        // The catalogue writes "wikipedia_en" and similar; that is still the project speaking.
        assertEquals("Wikipedia · nopic", ZimItemLabel.of(NAMES, "wikipedia", "wikipedia_en", "nopic"));
    }

    @Test
    public void aRealCreatorIsKeptAlongsideTheFlavour() {
        String label = ZimItemLabel.of(NAMES, "wikipedia", "Kiwix", "nopic");
        assertTrue(label, label.contains("Kiwix"));
        assertTrue(label, label.contains("nopic"));
    }

    @Test
    public void bothRedundantLeavesAllRatherThanAnEmptyTail() {
        // Dropping the creator AND the flavour would end the label on a separator, which reads
        // like a bug. This is the case the "All" literal exists for.
        assertEquals("Wikipedia · All", ZimItemLabel.of(NAMES, "wikipedia", "wikipedia", "all"));
    }

    @Test
    public void anAllFlavourWithARealCreatorNamesTheCreator() {
        assertEquals("Wikipedia · Kiwix", ZimItemLabel.of(NAMES, "wikipedia", "Kiwix", "all"));
    }

    // ---- machine tokens become words -----------------------------------------

    @Test
    public void underscoresAndHyphensInAFlavourAreSpaces() {
        assertEquals("Wikipedia · no pic", ZimItemLabel.of(NAMES, "wikipedia", "wikipedia", "no_pic"));
        assertEquals("Wikipedia · max full", ZimItemLabel.of(NAMES, "wikipedia", "wikipedia", "max-full"));
    }

    // ---- missing input --------------------------------------------------------

    @Test
    public void anAbsentFlavourIsTreatedAsAll() {
        assertEquals(ZimItemLabel.of(NAMES, "wikipedia", "Kiwix", "all"),
                ZimItemLabel.of(NAMES, "wikipedia", "Kiwix", null));
        assertEquals(ZimItemLabel.of(NAMES, "wikipedia", "Kiwix", "all"),
                ZimItemLabel.of(NAMES, "wikipedia", "Kiwix", ""));
    }

    @Test
    public void anAbsentCreatorDoesNotThrow() {
        assertEquals("Wikipedia · All", ZimItemLabel.of(NAMES, "wikipedia", null, "all"));
    }

    @Test
    public void anAbsentProjectDoesNotThrow() {
        // The catalogue should always carry one, but this runs on a user's tap and a crash here
        // would take down the start of a download that is otherwise fine.
        ZimItemLabel.of(NAMES, null, "Kiwix", "maxi");
        ZimItemLabel.of(NAMES, null, null, null);
    }

    @Test
    public void aFlavourDoesNotRepeatTheCategoryWord() {
        // K2GO-93: in the Medicine category the Wikipedia medicine files keep only the size word.
        assertEquals("Medicine \u00b7 wikipedia \u00b7 maxi", ZimItemLabel.of(NAMES, "medicine", "wikipedia", "medicine_maxi"));
        assertEquals("Medicine \u00b7 wikipedia", ZimItemLabel.of(NAMES, "medicine", "wikipedia", "medicine"));
        // "medicines" is another word, so it stays.
        assertEquals("Medicine \u00b7 nhs.uk \u00b7 medicines", ZimItemLabel.of(NAMES, "medicine", "nhs.uk", "medicines"));
    }
}
