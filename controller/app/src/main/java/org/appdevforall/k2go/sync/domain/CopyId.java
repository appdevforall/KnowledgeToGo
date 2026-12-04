/*
 * ============================================================================
 * Name        : CopyId.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The short ID of one Clone copy (K2GO-481, decision 9). The
 *               sender makes it when it starts to share and puts it in the
 *               QR, so both phones name the same copy. 4 characters, no
 *               look-alike characters (0/O, 1/I/L, 5/S, 8/B, 2/Z, 6/G, U/V),
 *               no personal data. A scanned ID is untrusted: it goes into a
 *               file and onto the screen, so only this alphabet passes.
 *               Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.domain;

import java.util.Random;

public final class CopyId {

    static final String ALPHABET = "ACEFHJKMNPRTWXY3479";
    public static final int LENGTH = 4;

    private CopyId() {
    }

    public static String generate(Random random) {
        StringBuilder sb = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return sb.toString();
    }

    public static boolean isValid(String id) {
        if (id == null || id.length() != LENGTH) return false;
        for (int i = 0; i < LENGTH; i++) {
            if (ALPHABET.indexOf(id.charAt(i)) < 0) return false;
        }
        return true;
    }

    /** The scanned ID when it is valid, else a new one: an older sender sends none. */
    public static String fromScanOrNew(String scanned, Random random) {
        return isValid(scanned) ? scanned : generate(random);
    }
}
