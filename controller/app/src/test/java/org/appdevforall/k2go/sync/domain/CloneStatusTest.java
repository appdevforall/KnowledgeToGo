package org.appdevforall.k2go.sync.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class CloneStatusTest {

    @Test
    public void doneRoundTrips() {
        CloneStatus s = CloneStatus.parse(CloneStatus.done("K7MF").format());
        assertEquals(CloneStatus.State.DONE, s.state);
        assertEquals("K7MF", s.copyId);
        assertEquals(100, s.pct);
        assertEquals(0, s.exit);
    }

    @Test
    public void stoppedRoundTripsWithItsPercentAndExit() {
        CloneStatus s = CloneStatus.parse(CloneStatus.stopped("K7MF", 63, 12).format());
        assertEquals(CloneStatus.State.STOPPED, s.state);
        assertEquals(63, s.pct);
        assertEquals(12, s.exit);
    }

    @Test
    public void aStoppedCopyIsNeverComplete() {
        assertEquals(99, CloneStatus.stopped("K7MF", 100, 0).pct);
        assertEquals(0, CloneStatus.stopped("K7MF", -5, 0).pct);
        assertNull(CloneStatus.parse("state=stopped id=K7MF pct=100 exit=0"));
        assertNull(CloneStatus.parse("state=done id=K7MF pct=63 exit=0"));
    }

    @Test
    public void onlyTheExactFormPasses() {
        assertEquals("K7MF", CloneStatus.parse("state=done id=K7MF pct=100 exit=0\r\n").copyId);
        assertNull(CloneStatus.parse(null));
        assertNull(CloneStatus.parse(""));
        assertNull(CloneStatus.parse("state=done id=K7MF pct=100"));
        assertNull(CloneStatus.parse("state=done id=K7MF pct=100 exit=0 extra=1"));
        assertNull(CloneStatus.parse("state=gone id=K7MF pct=100 exit=0"));
        assertNull(CloneStatus.parse("state=stopped id=K7MF pct=101 exit=0"));
        assertNull(CloneStatus.parse("state=done id=K7MF pct=100 exit=0\nstate=done id=K7MF pct=100 exit=0"));
    }

    @Test
    public void aBadCopyIdIsRefused() {
        assertNull(CloneStatus.parse("state=done id=K0MF pct=100 exit=0"));   // 0 is not in the alphabet
        assertNull(CloneStatus.parse("state=done id=k7mf pct=100 exit=0"));
    }

    @Test
    public void aLargeFileIsNotAStatus() {
        StringBuilder b = new StringBuilder("state=done id=K7MF pct=100 exit=0");
        while (b.length() <= CloneStatus.MAX_BYTES) b.append(' ');
        assertNull(CloneStatus.parse(b.toString()));
    }
}
