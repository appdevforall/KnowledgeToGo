/*
 * ============================================================================
 * Name        : ResetScriptTest.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * ============================================================================
 */
package org.appdevforall.k2go.proot.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ResetScriptTest {

    private static final String SCRIPT =
            ResetScript.build("/lib/libproot.so", "https://example.org/base/", "/ca.pem", "1.1.1.1", "8.8.8.8");

    private static int at(String text) {
        int i = SCRIPT.indexOf(text);
        assertTrue("missing: " + text, i >= 0);
        return i;
    }

    @Test
    public void downloadAndCheckComeBeforeTheWipe() {
        int wipe = at("rm -rf \"$ROOTFS_DIR\"");
        assertTrue(at("aria2c ") < wipe);
        assertTrue(at("xz -t ") < wipe);
    }

    @Test
    public void setupInsideDebianDoesNotUseTheAndroidTmpdir() {
        assertTrue(at("export TMPDIR=/tmp && ") < at("apt-get install"));
    }

    @Test
    public void aFailedSetupStopsBeforeSuccess() {
        int failure = SCRIPT.indexOf("exit 1", at("/root/.cache' || {"));
        assertTrue(failure >= 0 && failure < at("[SUCCESS]"));
    }

    @Test
    public void usesTheGivenPlaces() {
        at("URL=\"https://example.org/base/${TARBALL}\"");
        at("CA_CERT=\"/ca.pem\"");
        at("/lib/libproot.so --sysvipc");
        at("echo 'nameserver 1.1.1.1' > ");
        at("echo 'nameserver 8.8.8.8' >> ");
    }

    @Test
    public void noSecondNameServerWritesOneLine() {
        String one = ResetScript.build("/p", "https://example.org/", "/ca.pem", "1.1.1.1", "");
        assertEquals(one.indexOf("nameserver"), one.lastIndexOf("nameserver"));
        assertFalse(one.contains(">> \"$ROOTFS_DIR/etc/resolv.conf\""));
    }
}
