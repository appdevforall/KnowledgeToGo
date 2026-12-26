package org.appdevforall.k2go.help.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/** Pure-JVM tests for the translated-manual pick rule (K2GO-689). */
public class HelpLanguageTest {

    private static final List<String> ES = Collections.singletonList("es");

    @Test public void theLanguageMatchesWithAnyRegion() {
        assertEquals("es", HelpLanguage.pick("es", ES));
        assertEquals("es", HelpLanguage.pick("es-MX", ES));
        assertEquals("es", HelpLanguage.pick("es_419", ES));
        assertEquals("es", HelpLanguage.pick("ES-es", ES));
    }

    @Test public void englishAndUnknownLanguagesGetTheEnglishManual() {
        assertNull(HelpLanguage.pick("en-US", ES));
        assertNull(HelpLanguage.pick("fr-FR", ES));
        assertNull(HelpLanguage.pick("", ES));
        assertNull(HelpLanguage.pick(null, ES));
        assertNull(HelpLanguage.pick("es", Collections.emptyList()));
        assertNull(HelpLanguage.pick("es", null));
    }

    @Test public void theMostSpecificManualWins() {
        List<String> pt = Arrays.asList("pt", "pt-BR");
        assertEquals("pt-BR", HelpLanguage.pick("pt-BR", pt));
        assertEquals("pt", HelpLanguage.pick("pt-PT", pt));
        List<String> zh = Arrays.asList("zh", "zh-Hant");
        assertEquals("zh-Hant", HelpLanguage.pick("zh-Hant-TW", zh));
        assertEquals("zh", HelpLanguage.pick("zh-Hans-CN", zh));
        assertEquals("zh", HelpLanguage.pick("zh-CN", zh));
    }

    @Test public void serbianGetsTheManualOfItsScript() {
        List<String> sr = Arrays.asList("sr", "sr-Latn");
        assertEquals("sr-Latn", HelpLanguage.pick("sr-Latn-RS", sr));
        assertEquals("sr-Latn", HelpLanguage.pick("sr-Latn", sr));
        assertEquals("sr", HelpLanguage.pick("sr-Cyrl-RS", sr));
        assertEquals("sr", HelpLanguage.pick("sr-RS", sr));
    }

    @Test public void oldAndAlternateCodesMapToOneManual() {
        assertEquals("id", HelpLanguage.pick("in-ID", Collections.singletonList("id")));
        assertEquals("id", HelpLanguage.pick("id", Collections.singletonList("id")));
        assertEquals("he", HelpLanguage.pick("iw-IL", Collections.singletonList("he")));
        assertEquals("nb", HelpLanguage.pick("nb-NO", Collections.singletonList("nb")));
        assertEquals("nb", HelpLanguage.pick("no-NO", Collections.singletonList("nb")));
        assertEquals("nn", HelpLanguage.pick("nn-NO", Arrays.asList("nb", "nn")));
    }

    @Test public void chineseGetsTheManualOfItsScript() {
        List<String> zh = Arrays.asList("zh-CN", "zh-Hant");
        assertEquals("zh-Hant", HelpLanguage.pick("zh-Hant-TW", zh));
        assertEquals("zh-Hant", HelpLanguage.pick("zh-TW", zh));
        assertEquals("zh-Hant", HelpLanguage.pick("zh-HK", zh));
        assertEquals("zh-Hant", HelpLanguage.pick("zh-MO", zh));
        assertEquals("zh-CN", HelpLanguage.pick("zh-Hans-CN", zh));
        assertEquals("zh-CN", HelpLanguage.pick("zh-CN", zh));
        assertEquals("zh-CN", HelpLanguage.pick("zh-SG", zh));
        assertEquals("zh-CN", HelpLanguage.pick("zh", zh));
        assertEquals("zh-CN", HelpLanguage.pick("zh-Hans-HK", zh));
        assertNull(HelpLanguage.pick("zh-TW", Collections.singletonList("zh-CN")));
    }

    @Test public void onlyALanguageTagNamesAManual() {
        assertTrue(HelpLanguage.isManualName("es"));
        assertTrue(HelpLanguage.isManualName("pt-BR"));
        assertTrue(HelpLanguage.isManualName("zh-Hant"));
        assertTrue(HelpLanguage.isManualName("sr-Latn-RS"));
        assertFalse(HelpLanguage.isManualName(".."));
        assertFalse(HelpLanguage.isManualName("es/.."));
        assertFalse(HelpLanguage.isManualName(""));
        assertFalse(HelpLanguage.isManualName(null));
        assertFalse(HelpLanguage.isManualName("e"));
    }
}
