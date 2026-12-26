/*
 * ============================================================================
 * Name        : HelpManualSource.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-689. Port: the translated help manuals that the app carries.
 * ============================================================================
 */
package org.appdevforall.k2go.help.domain;

import java.util.List;

/** The translated help manuals that the app carries, and their preparation for the viewer. */
public interface HelpManualSource {

    /** The names of the translated manuals (BCP-47 tags, for example {@code "es"}). */
    List<String> languages();

    /**
     * Make the manual of {@code language} ready to serve. Blocks; call it off the main thread.
     *
     * @return true when the manual is ready, false when it could not be prepared
     */
    boolean prepare(String language);
}
