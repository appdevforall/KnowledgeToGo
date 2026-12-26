/*
 * ============================================================================
 * Name        : OpenHelpUseCase.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-689. The entry page of the help viewer for a topic and the user's language.
 * ============================================================================
 */
package org.appdevforall.k2go.help.domain;

/**
 * Resolves the page that the help viewer opens (K2GO-689): the translated manual of the user's
 * language when the app has it and can prepare it, else the English manual. A failure to prepare
 * a translation is never an error for the user: the English manual opens. Pure JVM.
 */
public final class OpenHelpUseCase {

    private final HelpManualSource source;

    public OpenHelpUseCase(HelpManualSource source) {
        this.source = source;
    }

    /**
     * The entry path for the viewer (see {@link HelpEntry#urlPath}). Blocks while a translated
     * manual is prepared; call it off the main thread.
     */
    public String entryPath(HelpTopic topic, String localeTag) {
        String language = HelpLanguage.pick(localeTag, source.languages());
        if (language != null && !source.prepare(language)) {
            language = null;
        }
        return HelpEntry.urlPath(topic, language);
    }
}
