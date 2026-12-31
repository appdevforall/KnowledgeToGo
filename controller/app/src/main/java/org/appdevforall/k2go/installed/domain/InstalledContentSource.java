/*
 * ============================================================================
 * Name        : InstalledContentSource.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-678. Port: read what one content system of the box has.
 * ============================================================================
 */
package org.appdevforall.k2go.installed.domain;

/**
 * One implementation per content system (Kiwix, Kolibri). The box is the one source: an
 * implementation keeps no copy, and a read that fails gives {@link InstalledSet#unknown()}.
 * Blocking: call it off the main thread.
 */
public interface InstalledContentSource {
    InstalledSet read();
}
