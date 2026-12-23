package org.appdevforall.k2go.sync.transport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** K2GO-661: rsync reaches the sender also when the default network is mobile data. */
public class SenderRouteTest {

    @Test
    public void relayOnlyWhenTheSenderIsOnANetworkThatIsNotTheDefault() {
        assertTrue(SenderRoute.needsRelay("wifi", "mobile"));
        assertTrue(SenderRoute.needsRelay("wifi", null));
        assertFalse(SenderRoute.needsRelay("wifi", "wifi"));
        assertFalse(SenderRoute.needsRelay(null, "mobile"));
        assertFalse(SenderRoute.needsRelay(null, null));
    }

    @Test
    public void senderNotReachedBehindTheRelayReadsAsADroppedHost() {
        assertEquals(SenderRoute.NOT_REACHED_EXIT, SenderRoute.exitCode(5, true));
        assertEquals(5, SenderRoute.exitCode(5, false));
        assertEquals(0, SenderRoute.exitCode(0, true));
    }

    /** A run that dials the sender address itself leaves by the default network. */
    @Test
    public void everyRsyncRunDialsThroughASenderRoute() throws IOException {
        Path main = Paths.get("src/main/java");
        int found = 0;
        List<Path> sources;
        try (Stream<Path> all = Files.walk(main)) {
            sources = all.filter(p -> p.toString().endsWith(".java")
                    && !p.endsWith("RsyncConfig.java")).collect(Collectors.toList());
        }
        for (Path p : sources) {
            String code = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
            for (int at = code.indexOf("buildRemoteUrl("); at >= 0; at = code.indexOf("buildRemoteUrl(", at + 1)) {
                String call = code.substring(at, code.indexOf(';', at));
                assertTrue(p + ": " + call, call.contains("route.host(), route.port()"));
                found++;
            }
        }
        assertTrue("no rsync run found: the scan is broken", found > 0);
    }
}
