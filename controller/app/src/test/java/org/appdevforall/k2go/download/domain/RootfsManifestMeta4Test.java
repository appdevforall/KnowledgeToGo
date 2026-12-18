package org.appdevforall.k2go.download.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The gate before a mirror download: the meta4 must be the one the bake signed. */
public class RootfsManifestMeta4Test {

    private static final String NAME = "k2go_2026.351_full_b012d8d_arm64-v8a.tar.gz";
    private static final long SIZE = 3952063975L;
    private static final String SHA = "ebbd80929f17f84cf47ff037b5eb500bca6f2a08e33b35c987491a672d09a7c2";
    private static final String M4 = "6730534b906e653bde36bedaa1811464f4badaec7d5149c10bc784ff96d37faa";
    // The real trusted comment of the 2026.351 full arm64 tarball (read from R2 on 2026-12-17).
    private static final String COMMENT = "k2go-rootfs v1 file=" + NAME + " size=" + SIZE + " sha256=" + SHA
            + " meta4=" + M4 + " usize=6503086080";
    private static final RootfsManifest.Target FULL_64 = new RootfsManifest.Target("full", "arm64-v8a");

    @Test
    public void trustsTheSignedMeta4() {
        assertEquals(RootfsManifest.Verdict.TRUSTED,
                RootfsManifest.judgeMeta4(COMMENT, M4, NAME, SIZE, SHA, FULL_64));
        assertEquals(RootfsManifest.Verdict.TRUSTED,
                RootfsManifest.judgeMeta4(COMMENT, M4.toUpperCase(), NAME, SIZE, SHA.toUpperCase(), FULL_64));
    }

    @Test
    public void aChangedMeta4IsAMismatch() {
        String other = "0" + M4.substring(1);
        assertEquals(RootfsManifest.Verdict.MISMATCH,
                RootfsManifest.judgeMeta4(COMMENT, other, NAME, SIZE, SHA, FULL_64));
        assertEquals(RootfsManifest.Verdict.MISMATCH,
                RootfsManifest.judgeMeta4(COMMENT, null, NAME, SIZE, SHA, FULL_64));
    }

    @Test
    public void aMeta4ThatNamesOtherBytesIsAMismatch() {
        assertEquals(RootfsManifest.Verdict.MISMATCH,
                RootfsManifest.judgeMeta4(COMMENT, M4, NAME, SIZE + 1, SHA, FULL_64));
        assertEquals(RootfsManifest.Verdict.MISMATCH,
                RootfsManifest.judgeMeta4(COMMENT, M4, NAME, SIZE, "1" + SHA.substring(1), FULL_64));
        assertEquals(RootfsManifest.Verdict.MISMATCH,
                RootfsManifest.judgeMeta4(COMMENT, M4, "k2go_2026.351_full_b012d8d_arm64-v8a.tar", SIZE, SHA, FULL_64));
    }

    @Test
    public void anotherTierOrAbiIsTheWrongTarget() {
        assertEquals(RootfsManifest.Verdict.WRONG_TARGET, RootfsManifest.judgeMeta4(COMMENT, M4, NAME, SIZE, SHA,
                new RootfsManifest.Target("basic", "arm64-v8a")));
        assertEquals(RootfsManifest.Verdict.WRONG_TARGET, RootfsManifest.judgeMeta4(COMMENT, M4, NAME, SIZE, SHA,
                new RootfsManifest.Target("full", "armeabi-v7a")));
    }

    @Test
    public void noSignatureOrNoMeta4FieldIsNotTrusted() {
        assertEquals(RootfsManifest.Verdict.NOT_AUTHENTIC,
                RootfsManifest.judgeMeta4(null, M4, NAME, SIZE, SHA, FULL_64));
        String noMeta4 = "k2go-rootfs v1 file=" + NAME + " size=" + SIZE + " sha256=" + SHA;
        assertEquals(RootfsManifest.Verdict.NO_MANIFEST,
                RootfsManifest.judgeMeta4(noMeta4, M4, NAME, SIZE, SHA, FULL_64));
        assertEquals(RootfsManifest.Verdict.NO_MANIFEST,
                RootfsManifest.judgeMeta4("untrusted text", M4, NAME, SIZE, SHA, FULL_64));
    }

    @Test
    public void bakeNameRejectsAPathOrAnotherTarget() {
        assertTrue(RootfsManifest.isBakeName(NAME, FULL_64));
        assertFalse(RootfsManifest.isBakeName("../" + NAME, FULL_64));
        assertFalse(RootfsManifest.isBakeName("x/" + NAME, FULL_64));
        assertFalse(RootfsManifest.isBakeName(NAME, new RootfsManifest.Target("basic", "arm64-v8a")));
        assertFalse(RootfsManifest.isBakeName(null, FULL_64));
    }
}
