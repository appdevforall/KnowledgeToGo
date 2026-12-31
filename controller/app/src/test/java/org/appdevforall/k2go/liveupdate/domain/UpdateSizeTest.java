package org.appdevforall.k2go.liveupdate.domain;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class UpdateSizeTest {

    @Test public void aKnownSizeIsAskedWithTheSize() {
        UpdateSize s = UpdateSize.of(false, 214105018L);
        assertEquals(UpdateSize.Ask.SIZE, s.ask());
        assertEquals(214105018L, s.bytes);
    }

    @Test public void upToDateNeedsNoDownload() {
        UpdateSize s = UpdateSize.of(true, 99L);
        assertEquals(UpdateSize.Ask.UP_TO_DATE, s.ask());
        assertEquals(0L, s.bytes);
    }

    @Test public void aSizeThatTheSourceDidNotGiveAsksWithoutASize() {
        assertEquals(UpdateSize.Ask.NO_SIZE, UpdateSize.of(false, 0L).ask());
        assertEquals(UpdateSize.Ask.NO_SIZE, UpdateSize.of(false, -5L).ask());
    }

    @Test public void noAnswerAsksWithoutASize() {
        assertEquals(UpdateSize.Ask.NO_SIZE, UpdateSize.unknown().ask());
    }
}
