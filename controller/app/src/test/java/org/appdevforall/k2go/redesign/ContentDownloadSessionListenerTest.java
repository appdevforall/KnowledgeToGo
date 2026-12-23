/*
 * ============================================================================
 * Name        : ContentDownloadSessionListenerTest.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-643: a download screen that closes late does not unhook the screen in front.
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class ContentDownloadSessionListenerTest {

    private final ContentDownloadSession session = new ContentDownloadSession("books");
    private final ContentDownloadSession.Listener restored = () -> { };
    private final ContentDownloadSession.Listener inFront = () -> { };

    /** After a theme change, the restored detail closes after the new detail took the slot. */
    @Test
    public void aScreenThatClosesLateKeepsTheScreenInFront() {
        session.setListener(restored);
        session.setListener(inFront);
        session.clearListener(restored);
        assertSame(inFront, session.listener);
    }

    @Test
    public void aScreenClearsItsOwnListener() {
        session.setListener(inFront);
        session.clearListener(inFront);
        assertNull(session.listener);
    }
}
