package org.appdevforall.k2go.sync.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CloneMarkTest {

    private static final String LIVE = "launch-b";
    private static final String DEAD = "launch-a";

    @Test
    public void aLiveReceiveInThisLaunchIsNotDamaged() {
        assertFalse(CloneMark.damaged(LIVE, CloneMark.liveLine("K7MF"), LIVE));
        assertNull(CloneMark.cause(LIVE, CloneMark.liveLine("K7MF"), LIVE));
        assertEquals("K7MF", CloneMark.copyId(LIVE, CloneMark.liveLine("K7MF")));
    }

    @Test
    public void aReceiveWhoseProcessDiedIsAFailedCopy() {
        assertTrue(CloneMark.damaged(DEAD, CloneMark.liveLine("K7MF"), LIVE));
        assertEquals(CloneMark.CAUSE_KILLED, CloneMark.cause(DEAD, CloneMark.liveLine("K7MF"), LIVE));
        assertEquals("K7MF", CloneMark.copyId(DEAD, CloneMark.liveLine("K7MF")));
    }

    @Test
    public void anInstallMarkerIsNotAClone() {
        assertFalse(CloneMark.damaged(DEAD, null, LIVE));
        assertFalse(CloneMark.damaged("DAMAGED", null, LIVE));
        assertFalse(CloneMark.damaged(null, null, LIVE));
        assertNull(CloneMark.copyId(DEAD, null));
    }

    @Test
    public void aFailedCopyKeepsItsIdAndCause() {
        String t = CloneMark.damagedToken("K7MF", CloneMark.CAUSE_CANCELLED);
        assertEquals("DAMAGED:CLONE:K7MF:cancelled", t);
        assertTrue(CloneMark.damaged(t, null, LIVE));
        assertEquals("K7MF", CloneMark.copyId(t, null));
        assertEquals(CloneMark.CAUSE_CANCELLED, CloneMark.cause(t, null, LIVE));
    }

    @Test
    public void theTokenOfAnOlderVersionStillReadsAsAFailedCopy() {
        assertTrue(CloneMark.damaged("DAMAGED:CLONE", null, LIVE));
        assertNull(CloneMark.copyId("DAMAGED:CLONE", null));
        assertEquals(CloneMark.CAUSE_FAILED, CloneMark.cause("DAMAGED:CLONE", null, LIVE));
    }

    @Test
    public void badValuesDoNotGetIntoTheMarker() {
        assertEquals("DAMAGED:CLONE::failed", CloneMark.damagedToken("x:y", "a:b\nc"));
        assertEquals("CLONE", CloneMark.liveLine("../.."));
        // A receive with no valid ID still reads as a failed copy when its process died.
        assertTrue(CloneMark.damaged(DEAD, CloneMark.liveLine(null), LIVE));
        assertNull(CloneMark.copyId(DEAD, CloneMark.liveLine(null)));
        assertFalse(CloneMark.damaged(DEAD, "CLONED", LIVE));
        assertNull(CloneMark.copyId("DAMAGED:CLONE:..:failed", null));
    }
}
