/*
 * ============================================================================
 * Name        : FreeSpacePreflightTest.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The destructive preflight counts the space a run deletes first
 *               (a reinstall deletes the current rootfs before the download).
 * ============================================================================
 */
package org.appdevforall.k2go.storage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FreeSpacePreflightTest {

    private static final long MIB = 1024L * 1024;
    private static final long GIB = 1024L * MIB;

    // The case seen on a 32-bit phone: Full 32-bit peak 9.52 GiB (+2 GiB floor), 10.80 GiB free,
    // and a current rootfs of 3.09 GiB that the reinstall deletes first.
    private static final long NEED = 10_223_054_889L;
    private static final long FREE = 11_324_716L * 1024L;
    private static final long ROOTFS = 3_238_804L * 1024L;

    @Test
    public void withoutTheReclaimTheReinstallIsRefused() {
        FreeSpacePreflight.Result r = FreeSpacePreflight.evaluate(FREE, NEED, 0L);
        assertFalse(r.ok);
        // The phone reported 725 MiB; free space moved a little before it was measured here.
        assertTrue(r.shortfallBytes > 700L * MIB && r.shortfallBytes < 760L * MIB);
    }

    @Test
    public void theSpaceTheWipeFreesCountsAsFree() {
        FreeSpacePreflight.Result r = FreeSpacePreflight.evaluate(FREE, NEED, ROOTFS);
        assertTrue(r.ok);
        assertEquals(0L, r.shortfallBytes);
    }

    @Test
    public void stillRefusedWhenEvenTheReclaimIsNotEnough() {
        FreeSpacePreflight.Result r = FreeSpacePreflight.evaluate(1L * GIB, NEED, 1L * GIB);
        assertFalse(r.ok);
        assertTrue(r.shortfallBytes > 0L);
    }

    @Test
    public void unknownFreeSpaceStaysUnknownAndRefuses() {
        assertFalse(FreeSpacePreflight.evaluate(null, NEED, ROOTFS).ok);
        assertFalse(FreeSpacePreflight.evaluate(-1L, NEED, ROOTFS).ok);
    }

    @Test
    public void aNegativeReclaimIsIgnoredAndASumThatOverflowsSaturates() {
        assertFalse(FreeSpacePreflight.evaluate(FREE, NEED, -5L * GIB).ok);
        assertTrue(FreeSpacePreflight.evaluate(Long.MAX_VALUE - 1L, NEED, Long.MAX_VALUE).ok);
    }
}
