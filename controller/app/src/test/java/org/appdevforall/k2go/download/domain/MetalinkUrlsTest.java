package org.appdevforall.k2go.download.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

/** The mirror copy of the meta4 keeps its size and hashes and names only the mirror. */
public class MetalinkUrlsTest {

    private static final String NAME = "k2go_2026.351_basic_b012d8d_arm64-v8a.tar.gz";
    private static final String SHA = "ebbd80929f17f84cf47ff037b5eb500bca6f2a08e33b35c987491a672d09a7c2";
    private static final String XML =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<metalink xmlns=\"urn:ietf:params:xml:ns:metalink\" version=\"4.0\">\n"
            + "  <file name=\"" + NAME + "\">\n"
            + "    <size>1487371808</size>\n"
            + "    <hash type=\"sha-256\">" + SHA + "</hash>\n"
            + "    <url priority=\"10\">https://pub-x.r2.dev/" + NAME + "</url>\n"
            + "    <url priority=\"20\">https://other.example/" + NAME + "</url>\n"
            + "  </file>\n"
            + "</metalink>\n";

    @Test
    public void pointsEveryUrlAtTheMirror() throws Exception {
        String out = MetalinkUrls.pointAt(XML, "http://192.168.1.100:8080/rootfs", NAME);
        assertFalse(out.contains("r2.dev"));
        assertFalse(out.contains("other.example"));
        MetalinkFile mf = MetalinkFile.parse(new ByteArrayInputStream(out.getBytes(StandardCharsets.UTF_8)));
        assertEquals(2, mf.mirrors().size());
        for (String u : mf.mirrors()) {
            assertEquals("http://192.168.1.100:8080/rootfs/" + NAME, u);
        }
        assertEquals(NAME, mf.fileName());
        assertEquals(1487371808L, mf.sizeBytes());
        assertEquals(SHA, mf.sha256());
        assertTrue(out.contains("priority=\"10\""));
    }

    @Test
    public void noUrlMeansNoMirrorCopy() {
        assertNull(MetalinkUrls.pointAt("<metalink><file name=\"a\"></file></metalink>", "http://h", NAME));
        assertNull(MetalinkUrls.pointAt(null, "http://h", NAME));
    }

    @Test
    public void dollarAndBackslashInTheTargetAreLiteral() {
        String out = MetalinkUrls.pointAt("<url>x</url>", "http://h/$1", "a\\b");
        assertEquals("<url>http://h/$1/a\\b</url>", out);
    }
}
