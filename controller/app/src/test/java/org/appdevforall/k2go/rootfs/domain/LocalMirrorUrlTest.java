package org.appdevforall.k2go.rootfs.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** The marker value becomes a URL and XML text: only a plain http(s) base passes. */
public class LocalMirrorUrlTest {

    @Test
    public void acceptsAPlainLanBase() {
        assertEquals("http://192.168.1.100:8080/rootfs", LocalMirrorUrl.parse("http://192.168.1.100:8080/rootfs"));
        assertEquals("http://mirror.lan/rootfs", LocalMirrorUrl.parse("http://mirror.lan/rootfs/"));
        assertEquals("https://192.168.1.5", LocalMirrorUrl.parse("https://192.168.1.5"));
    }

    @Test
    public void trimsTheNewlineThatEchoWrites() {
        assertEquals("http://10.0.0.2:8080/rootfs", LocalMirrorUrl.parse("  http://10.0.0.2:8080/rootfs\n"));
        assertEquals("http://10.0.0.2:8080/rootfs", LocalMirrorUrl.parse("http://10.0.0.2:8080/rootfs\r\n"));
    }

    @Test
    public void rejectsOtherSchemesAndEmptyValues() {
        assertNull(LocalMirrorUrl.parse(null));
        assertNull(LocalMirrorUrl.parse(""));
        assertNull(LocalMirrorUrl.parse("   "));
        assertNull(LocalMirrorUrl.parse("ftp://10.0.0.2/rootfs"));
        assertNull(LocalMirrorUrl.parse("file:///sdcard/rootfs"));
        assertNull(LocalMirrorUrl.parse("10.0.0.2:8080/rootfs"));
        assertNull(LocalMirrorUrl.parse("http://"));
    }

    @Test
    public void rejectsXmlAndShellCharactersAndExtraParts() {
        assertNull(LocalMirrorUrl.parse("http://10.0.0.2/root\"fs"));
        assertNull(LocalMirrorUrl.parse("http://10.0.0.2/a<b>"));
        assertNull(LocalMirrorUrl.parse("http://10.0.0.2/a&b"));
        assertNull(LocalMirrorUrl.parse("http://10.0.0.2/a b"));
        assertNull(LocalMirrorUrl.parse("http://10.0.0.2/a\nhttp://evil/"));
        assertNull(LocalMirrorUrl.parse("http://10.0.0.2/rootfs?x=1"));
        assertNull(LocalMirrorUrl.parse("http://10.0.0.2/rootfs#x"));
        assertNull(LocalMirrorUrl.parse("http://user:pass@10.0.0.2/rootfs"));
        assertNull(LocalMirrorUrl.parse("http://10.0.0.2/$(reboot)"));
    }

    @Test
    public void baseOfAMeta4UrlIsTheSafeMirrorBase() {
        assertEquals("http://192.168.1.100:8080/rootfs",
                LocalMirrorUrl.baseOf("http://192.168.1.100:8080/rootfs/latest_full_arm64-v8a.meta4"));
        assertEquals("http://10.0.0.2", LocalMirrorUrl.baseOf("http://10.0.0.2/dev_latest_basic_armeabi-v7a.meta4"));
        assertNull(LocalMirrorUrl.baseOf("http://10.0.0.2/a\"b/latest_full_arm64-v8a.meta4"));
        assertNull(LocalMirrorUrl.baseOf("latest_full_arm64-v8a.meta4"));
        assertNull(LocalMirrorUrl.baseOf(null));
    }

    @Test
    public void rejectsABadPortAndALongValue() {
        assertEquals("http://10.0.0.2:65535", LocalMirrorUrl.parse("http://10.0.0.2:65535"));
        assertNull(LocalMirrorUrl.parse("http://10.0.0.2:65536/rootfs"));
        assertNull(LocalMirrorUrl.parse("http://10.0.0.2:99999/rootfs"));
        StringBuilder sb = new StringBuilder("http://10.0.0.2/");
        while (sb.length() <= LocalMirrorUrl.MAX_LENGTH) sb.append('a');
        assertNull(LocalMirrorUrl.parse(sb.toString()));
    }
}
