package org.appdevforall.k2go.zimcatalog.domain;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Pure-JVM tests for the category rule: the chosen medical references show under "medicine". */
public class ZimCategoryRuleTest {

    private static final String MED = ZimCategoryRule.MEDICINE;

    @Test public void mdwikiGoesToMedicine() {
        assertEquals(MED, ZimCategoryRule.categoryOf("other", "mdwiki_en_all_2025-11.zim"));
        assertEquals(MED, ZimCategoryRule.categoryOf("other", "mdwiki_en_all_maxi_2025-11.zim"));
    }

    @Test public void wikipediaMedicineGoesToMedicineInEveryLanguage() {
        assertEquals(MED, ZimCategoryRule.categoryOf("wikipedia", "wikipedia_en_medicine_maxi_2026-04.zim"));
        assertEquals(MED, ZimCategoryRule.categoryOf("wikipedia", "wikipedia_es_medicine_nopic_2026-07.zim"));
        assertEquals(MED, ZimCategoryRule.categoryOf("wikipedia", "wikipedia_bpy_medicine_maxi_2026-07.zim"));
        // No flavour after "medicine" (uk ships one like this).
        assertEquals(MED, ZimCategoryRule.categoryOf("wikipedia", "wikipedia_uk_medicine_2026-07.zim"));
    }

    @Test public void otherWikipediaFilesStayInTheirDirectory() {
        assertEquals("wikipedia", ZimCategoryRule.categoryOf("wikipedia", "wikipedia_en_all_maxi_2026-02.zim"));
        assertEquals("wikipedia", ZimCategoryRule.categoryOf("wikipedia", "wikipedia_en_chemistry_maxi_2026-02.zim"));
        // A word that only starts with "medicine" is not the medicine selection.
        assertEquals("wikipedia", ZimCategoryRule.categoryOf("wikipedia", "wikipedia_en_medicinexyz_2026-02.zim"));
    }

    @Test public void otherMedicalReferencesGoToMedicine() {
        assertEquals(MED, ZimCategoryRule.categoryOf("other", "wikem_en_all_maxi_2026-07.zim"));
        assertEquals(MED, ZimCategoryRule.categoryOf("other", "wikem_en_all_nopic_2026-07.zim"));
        assertEquals(MED, ZimCategoryRule.categoryOf("other", "zimgit-medicine_en_2024-08.zim"));
        assertEquals(MED, ZimCategoryRule.categoryOf("libretexts", "libretexts.org_en_med_2025-01.zim"));
        assertEquals(MED, ZimCategoryRule.categoryOf("zimit", "medlineplus.gov_en_all_2025-01.zim"));
        assertEquals(MED, ZimCategoryRule.categoryOf("zimit", "medlineplus.gov_es_all_2024-12.zim"));
        assertEquals(MED, ZimCategoryRule.categoryOf("zimit", "nhs.uk_en_medicines_2025-12.zim"));
        assertEquals(MED, ZimCategoryRule.categoryOf("zimit", "wwwnc.cdc.gov_en_all_2024-11.zim"));
    }

    @Test public void neighboursOfTheMedicalSourcesStayWhereTheyAre() {
        // Other LibreTexts and NHS selections, and health content that was not chosen, keep their directory.
        assertEquals("libretexts", ZimCategoryRule.categoryOf("libretexts", "libretexts.org_en_bio_2025-01.zim"));
        assertEquals("libretexts", ZimCategoryRule.categoryOf("libretexts", "libretexts.org_en_medx_2025-01.zim"));
        assertEquals("zimit", ZimCategoryRule.categoryOf("zimit", "nhs.uk_en_conditions_2025-12.zim"));
        assertEquals("zimit", ZimCategoryRule.categoryOf("zimit", "cdc.gov_en_all_2024-11.zim"));
        assertEquals("ted", ZimCategoryRule.categoryOf("ted", "ted_mul_medicine_2026-04.zim"));
        assertEquals("stack_exchange", ZimCategoryRule.categoryOf("stack_exchange",
                "medicalsciences.stackexchange.com_en_all_2026-02.zim"));
        assertEquals("zimit", ZimCategoryRule.categoryOf("zimit", "fas-military-medicine_en_2025-06.zim"));
    }

    @Test public void nullOrNonZimNameKeepsTheDirectory() {
        assertEquals("other", ZimCategoryRule.categoryOf("other", null));
        assertEquals("other", ZimCategoryRule.categoryOf("other", "mdwiki_en_all_2025-11.zim.aria2"));
    }
}
