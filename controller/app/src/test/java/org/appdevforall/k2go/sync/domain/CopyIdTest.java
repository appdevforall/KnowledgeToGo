package org.appdevforall.k2go.sync.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Random;

import org.junit.Test;

public class CopyIdTest {

    @Test
    public void generatedIdsAreValid() {
        Random r = new Random(7);
        for (int i = 0; i < 1000; i++) assertTrue(CopyId.isValid(CopyId.generate(r)));
    }

    @Test
    public void theAlphabetHasNoLookAlikes() {
        for (char c : "0O1IL5S8B2Z6GUVQD".toCharArray()) {
            assertEquals(-1, CopyId.ALPHABET.indexOf(c));
        }
    }

    @Test
    public void onlyFourCharactersOfTheAlphabetPass() {
        assertTrue(CopyId.isValid("K7MF"));
        assertFalse(CopyId.isValid(null));
        assertFalse(CopyId.isValid(""));
        assertFalse(CopyId.isValid("K7M"));
        assertFalse(CopyId.isValid("K7MFA"));
        assertFalse(CopyId.isValid("k7mf"));
        assertFalse(CopyId.isValid("K7M:"));
        assertFalse(CopyId.isValid("K7M\n"));
    }

    @Test
    public void aMissingOrBadScannedIdGetsANewOne() {
        Random r = new Random(1);
        assertEquals("K7MF", CopyId.fromScanOrNew("K7MF", r));
        assertTrue(CopyId.isValid(CopyId.fromScanOrNew(null, r)));
        assertTrue(CopyId.isValid(CopyId.fromScanOrNew("../x", r)));
    }
}
