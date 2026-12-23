/*
 * ============================================================================
 * Name        : MapsRegionClientTest.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-583. An overlap answer from the box is told apart from a network failure.
 *               K2GO-672. The app waits for a delete longer than the box does, and a failed delete
 *               call counts as done when the box no longer lists the region.
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MapsRegionClientTest {

    @Test
    public void deleteWaitsLongerThanTheDefault() {
        assertEquals(MapsRegionClient.DELETE_READ_TIMEOUT_MS,
                MapsRegionClient.readTimeoutMs("http://127.0.0.1:8085/k2go-api/maps/delete"));
        assertEquals(65_000, MapsRegionClient.readTimeoutMs("http://127.0.0.1:8085/k2go-api/maps/estimate"));
        assertEquals(5_000, MapsRegionClient.readTimeoutMs("http://127.0.0.1:8085/k2go-api/maps/regions"));
        assertEquals(5_000, MapsRegionClient.readTimeoutMs("http://127.0.0.1:8085/k2go-api/maps/jobs/7/cancel"));
    }

    /** The box stops a delete after DELETE_TIMEOUT_MS. If that limit grows past the app limit, the app
     *  gives up first and shows a false error again (K2GO-672). Read the real box source. */
    @Test
    public void appDeleteLimitStaysAboveTheBoxLimit() throws Exception {
        File src = new File("../../static/dashboard/sockets/maps.exec.ts");
        assertTrue("box source not found: " + src.getAbsolutePath(), src.isFile());
        String ts = new String(Files.readAllBytes(src.toPath()), StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("const DELETE_TIMEOUT_MS\\s*=\\s*([0-9_]+)\\s*;").matcher(ts);
        assertTrue("DELETE_TIMEOUT_MS not found in " + src, m.find());
        int boxMs = Integer.parseInt(m.group(1).replace("_", ""));
        assertTrue("app " + MapsRegionClient.DELETE_READ_TIMEOUT_MS + " ms <= box " + boxMs + " ms",
                MapsRegionClient.DELETE_READ_TIMEOUT_MS > boxMs);
    }

    @Test
    public void failedDeleteIsDoneWhenTheBoxNoLongerListsTheRegion() throws Exception {
        assertTrue(MapsRegionClient.deletedOnBox(new JSONObject("{}"), "monaco"));
        assertTrue(MapsRegionClient.deletedOnBox(new JSONObject("{\"other\":{}}"), "monaco"));
    }

    @Test
    public void failedDeleteStaysAnErrorWhenTheRegionIsListedOrTheListIsUnknown() throws Exception {
        assertFalse(MapsRegionClient.deletedOnBox(new JSONObject("{\"monaco\":{\"bbox\":[1,2,3,4]}}"), "monaco"));
        assertFalse(MapsRegionClient.deletedOnBox(null, "monaco"));
    }

    @Test
    public void boxOverlapAnswerIsAnOverlap() {
        assertTrue(MapsRegionClient.isOverlap("HTTP 409: {\"error\":\"overlaps an existing region\"}"));
        assertTrue(MapsRegionClient.isOverlap("error: you cannot download OVERLAPPING full quality regions"));
    }

    @Test
    public void networkAndOtherFailuresAreNotAnOverlap() {
        assertFalse(MapsRegionClient.isOverlap(null));
        assertFalse(MapsRegionClient.isOverlap("failed to connect to /127.0.0.1 (port 8085)"));
        assertFalse(MapsRegionClient.isOverlap("HTTP 504: {\"error\":\"estimate timed out\"}"));
        assertFalse(MapsRegionClient.isOverlap("HTTP 500: {\"error\":\"Error: spawn sudo ENOENT\"}"));
        assertFalse(MapsRegionClient.isOverlap("timeout after 4090 ms"));
        // A 409 that is not an overlap (a busy lock) must keep the Retry path.
        assertFalse(MapsRegionClient.isOverlap("HTTP 409: {\"error\":\"another map region download or delete is running\",\"busy\":true}"));
    }
}
