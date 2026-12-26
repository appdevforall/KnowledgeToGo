package org.appdevforall.k2go.help.domain;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Pure-JVM tests for the (topic, language) -> viewer path resolver (K2GO-410, K2GO-689). */
public class HelpEntryTest {

    @Test public void englishTopicsResolveToTheBundledManual() {
        assertEquals("assets/help/index.html", HelpEntry.urlPath(HelpTopic.HOME, null));
        assertEquals("assets/help/app-install.html", HelpEntry.urlPath(HelpTopic.INSTALL, null));
        assertEquals("assets/help/app-install.html", HelpEntry.urlPath(HelpTopic.INSTALL, ""));
    }

    @Test public void aTranslatedManualResolvesUnderItsLanguage() {
        assertEquals("help/es/index.html", HelpEntry.urlPath(HelpTopic.HOME, "es"));
        assertEquals("help/pt-BR/app-install.html", HelpEntry.urlPath(HelpTopic.INSTALL, "pt-BR"));
    }

    @Test public void nullTopicResolvesToHome() {
        assertEquals("assets/help/index.html", HelpEntry.urlPath(null, null));
        assertEquals("help/es/index.html", HelpEntry.urlPath(null, "es"));
    }
}
