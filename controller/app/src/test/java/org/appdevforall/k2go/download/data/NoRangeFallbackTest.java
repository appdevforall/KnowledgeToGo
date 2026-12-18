package org.appdevforall.k2go.download.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class NoRangeFallbackTest {

    @Test
    public void onlyAWholeFileAnswerNeedsTheFallback() {
        assertTrue(NoRangeFallback.wholeFileAnswer(200));
        assertFalse(NoRangeFallback.wholeFileAnswer(206));
        assertFalse(NoRangeFallback.wholeFileAnswer(404));
        assertFalse(NoRangeFallback.wholeFileAnswer(416));
    }

    @Test
    public void anUnreachableServerKeepsTheMainPath() {
        assertFalse(NoRangeFallback.needed("http://127.0.0.1:1/rootfs/x.tar.gz"));
        assertFalse(NoRangeFallback.needed(""));
    }

    @Test
    public void applyRemovesThePartialAndAddsTheFlagsLast() throws Exception {
        File dir = Files.createTempDirectory("norange").toFile();
        File part = new File(dir, "k2go.tar.gz");
        File control = new File(dir, "k2go.tar.gz.aria2");
        File other = new File(dir, "keep.txt");
        assertTrue(part.createNewFile() && control.createNewFile() && other.createNewFile());

        List<String> command = new ArrayList<>(Arrays.asList("aria2c", "--split=4"));
        NoRangeFallback.apply(command, dir, "k2go.tar.gz");

        assertFalse(part.exists());
        assertFalse(control.exists());
        assertTrue(other.exists());
        assertEquals(Arrays.asList("aria2c", "--split=4", "--split=1", "--max-connection-per-server=1"), command);
    }
}
