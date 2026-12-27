package org.appdevforall.k2go.help.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/** Pure-JVM tests for the help viewer entry rule (K2GO-689). */
public class OpenHelpUseCaseTest {

    private static final class FakeSource implements HelpManualSource {
        final List<String> prepared = new ArrayList<>();
        final boolean prepareWorks;

        FakeSource(boolean prepareWorks) {
            this.prepareWorks = prepareWorks;
        }

        @Override public List<String> languages() {
            return Collections.singletonList("es");
        }

        @Override public boolean prepare(String language) {
            prepared.add(language);
            return prepareWorks;
        }
    }

    @Test public void aTranslatedManualIsPreparedAndOpened() {
        FakeSource source = new FakeSource(true);
        assertEquals("help/es/app-install.html",
                new OpenHelpUseCase(source).entryPath(HelpTopic.INSTALL, "es-AR"));
        assertEquals(Collections.singletonList("es"), source.prepared);
    }

    @Test public void aFailedPreparationOpensTheEnglishManual() {
        assertEquals("assets/help/index.html",
                new OpenHelpUseCase(new FakeSource(false)).entryPath(HelpTopic.HOME, "es"));
    }

    @Test public void noTranslationNeedsNoPreparation() {
        FakeSource source = new FakeSource(true);
        assertEquals("assets/help/index.html",
                new OpenHelpUseCase(source).entryPath(HelpTopic.HOME, "de-DE"));
        assertTrue(source.prepared.isEmpty());
    }
}
