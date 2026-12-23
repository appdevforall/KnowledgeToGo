package org.appdevforall.k2go.download.data;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TarballProbeTest {

    private static final long SIZE = 3952546825L;

    @Test
    public void aServedFileOfTheRightSizeMatches() {
        assertTrue(TarballProbe.matches(206, "bytes 0-0/3952546825", "1", SIZE));
        assertTrue(TarballProbe.matches(200, null, "3952546825", SIZE));
    }

    @Test
    public void aCutFileDoesNotMatch() {
        assertFalse(TarballProbe.matches(206, "bytes 0-0/1048576", "1", SIZE));
        assertFalse(TarballProbe.matches(200, null, "1048576", SIZE));
    }

    @Test
    public void aMissingOrEmptyFileDoesNotMatch() {
        assertFalse(TarballProbe.matches(404, null, "19", SIZE));
        assertFalse(TarballProbe.matches(416, "bytes */0", "0", SIZE));
        assertFalse(TarballProbe.matches(500, null, null, SIZE));
    }

    @Test
    public void anUnknownSizeIsLeftToTheDownload() {
        assertTrue(TarballProbe.matches(206, "bytes 0-0/*", "1", SIZE));
        assertTrue(TarballProbe.matches(206, null, "1", SIZE));
        assertTrue(TarballProbe.matches(200, null, null, SIZE));
    }

    @Test
    public void anUnreachableServerDoesNotServe() {
        assertFalse(TarballProbe.served("http://127.0.0.1:1/rootfs/x.tar.gz", SIZE));
        assertFalse(TarballProbe.served("", SIZE));
    }
}
