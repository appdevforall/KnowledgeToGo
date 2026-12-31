package org.appdevforall.k2go.phyphox.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class PhyphoxVersionLabelTest {

    @Test public void keepsAVersionName() {
        assertEquals("1.2.0", PhyphoxVersionLabel.of("1.2.0"));
        assertEquals("1.1.16-beta+2", PhyphoxVersionLabel.of("1.1.16-beta+2"));
    }

    @Test public void trimsSpace() {
        assertEquals("1.2.0", PhyphoxVersionLabel.of(" 1.2.0\n"));
    }

    @Test public void noVersionGivesNull() {
        assertNull(PhyphoxVersionLabel.of(null));
        assertNull(PhyphoxVersionLabel.of(""));
        assertNull(PhyphoxVersionLabel.of("   "));
    }

    @Test public void rejectsTextThatIsNotAVersion() {
        assertNull(PhyphoxVersionLabel.of("<b>1.2</b>"));
        assertNull(PhyphoxVersionLabel.of("1.2.0\nInstall now"));
        assertNull(PhyphoxVersionLabel.of("1.2 beta"));
        assertNull(PhyphoxVersionLabel.of(".1"));
        assertNull(PhyphoxVersionLabel.of("1234567890123456789012345678901234"));
    }
}
