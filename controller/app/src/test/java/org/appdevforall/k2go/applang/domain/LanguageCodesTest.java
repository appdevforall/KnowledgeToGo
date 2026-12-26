package org.appdevforall.k2go.applang.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** K2GO-693: the one table of language-code aliases. */
public class LanguageCodesTest {

    @Test
    public void norwegianIsNbInTheAppAndTheCatalogAndNoInTheHelp() {
        for (String code : new String[]{"nb", "no", "nb-NO", "no-NO", "NB", "nb_NO"}) {
            assertEquals(code, "nb", LanguageCodes.catalog(code));
            assertEquals(code, "no", LanguageCodes.help(code));
        }
        assertEquals("nb", LanguageCodes.appTag("no"));
        assertEquals("nb-NO", LanguageCodes.appTag("no-NO"));
        assertEquals("nb", LanguageCodes.appTag("nb"));
    }

    @Test
    public void aCatalogFileUnderTheOldNorwegianCodeShowsForNb() {
        assertEquals("nb", LanguageCodes.catalogFile("no"));
        assertEquals("nb", LanguageCodes.catalogFile("nb"));
        assertEquals("nn", LanguageCodes.catalogFile("nn"));
        assertEquals("he", LanguageCodes.catalogFile("iw"));
        // A code with a script or region keeps its own files: no mix of writing systems.
        assertEquals("zh-hant", LanguageCodes.catalogFile("zh-hant"));
        assertEquals("zh", LanguageCodes.catalogFile("zh"));
        assertEquals("en", LanguageCodes.catalogFile(" EN "));
    }

    /** Huawei EMUI 9 completes a bare "sr" as Latin: the Cyrillic picker entry showed Latin. */
    @Test
    public void serbianInTheAppAlwaysNamesItsScript() {
        assertEquals("sr-Cyrl", LanguageCodes.appTag("sr"));
        assertEquals("sr-Cyrl-RS", LanguageCodes.appTag("sr-RS"));
        assertEquals("sr-Cyrl", LanguageCodes.appTag("sr-Cyrl"));
        assertEquals("sr-Latn", LanguageCodes.appTag("sr-Latn"));
        assertEquals("sr-Latn-ME", LanguageCodes.appTag("sr-Latn-ME"));
        assertEquals("sr", LanguageCodes.catalog("sr-Cyrl"));
        assertEquals("sr", LanguageCodes.help("sr-Cyrl"));
    }

    @Test
    public void nynorskKeepsItsCatalogFilesAndGetsTheNorwegianTooltips() {
        assertEquals("nn", LanguageCodes.appTag("nn"));
        assertEquals("nn", LanguageCodes.catalog("nn-NO"));
        assertEquals("no", LanguageCodes.help("nn"));
    }

    @Test
    public void indonesianIsIdInTheCatalogAndInInTheHelp() {
        assertEquals("id", LanguageCodes.catalog("in"));
        assertEquals("id", LanguageCodes.catalog("id-ID"));
        assertEquals("in", LanguageCodes.help("id"));
        assertEquals("in", LanguageCodes.help("in-ID"));
        assertEquals("id", LanguageCodes.appTag("in"));
    }

    @Test
    public void legacyJavaCodesBecomeTheModernCatalogCodes() {
        assertEquals("he", LanguageCodes.catalog("iw"));
        assertEquals("yi", LanguageCodes.catalog("ji"));
    }

    @Test
    public void aCodeWithNoRowIsTheSameInEveryConsumer() {
        assertEquals("ru", LanguageCodes.catalog("ru-RU"));
        assertEquals("zh", LanguageCodes.catalog("zh-Hant-TW"));
        assertEquals("sr", LanguageCodes.help("sr-Latn"));
        assertEquals("ru-RU", LanguageCodes.appTag("ru-RU"));
        assertEquals("zh-CN", LanguageCodes.appTag(" zh-CN "));
    }

    @Test
    public void blankGivesEmpty() {
        assertEquals("", LanguageCodes.appTag(null));
        assertEquals("", LanguageCodes.appTag("  "));
        assertEquals("", LanguageCodes.catalog(null));
        assertEquals("", LanguageCodes.help(""));
    }

    @Test
    public void anOldStoredTagSelectsItsLanguageInThePicker() {
        List<AppLanguage> list = SupportedAppLanguages.forPicker("sys");
        int nb = SupportedAppLanguages.indexOfTag(list, "nb");
        assertTrue(nb > 0);
        assertEquals(nb, SupportedAppLanguages.indexOfTag(list, "no"));
        int sr = SupportedAppLanguages.indexOfTag(list, "sr-Cyrl");
        assertTrue(sr > 0);
        assertEquals(sr, SupportedAppLanguages.indexOfTag(list, "sr"));
    }

    /**
     * Each picker language uses the code that phones ask for, has its values folder (with the
     * strings) and its locales_config entry. A language under a code that no phone sends (the old
     * "no") showed English to every phone in that language.
     */
    @Test
    public void eachPickerLanguageHasItsFolderAndLocaleConfigEntry() throws Exception {
        String config = new String(Files.readAllBytes(
                new File("src/main/res/xml/locales_config.xml").toPath()), StandardCharsets.UTF_8);
        Set<String> configTags = new HashSet<>();
        Matcher m = Pattern.compile("android:name=\"([^\"]+)\"").matcher(config);
        while (m.find()) configTags.add(m.group(1));

        List<AppLanguage> list = SupportedAppLanguages.forPicker("sys");
        assertEquals(list.size() - 1, configTags.size());
        for (AppLanguage l : list) {
            if (l.isSystemDefault()) continue;
            String tag = l.tag();
            assertEquals("not the code that phones ask for: " + tag,
                    tag, LanguageCodes.appTag(tag));
            assertTrue("no locales_config entry: " + tag, configTags.contains(tag));
            if (tag.equals("en")) continue;
            assertTrue("no strings for " + tag + " in " + folder(tag),
                    new File("src/main/res/" + folder(tag) + "/strings.xml").isFile());
        }
    }

    /**
     * values folder of a tag: "zh-CN" -> values-zh-rCN, "sr-Cyrl" -> values-b+sr+Cyrl; Android
     * keeps "in" for Indonesian.
     */
    private static String folder(String tag) {
        String[] p = tag.split("-");
        String lang = p[0].equals("id") ? "in" : p[0];
        if (p.length == 1) return "values-" + lang;
        return p[1].length() == 4
                ? "values-b+" + lang + "+" + p[1]
                : "values-" + lang + "-r" + p[1];
    }
}
