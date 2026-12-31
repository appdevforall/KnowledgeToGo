package org.appdevforall.k2go.installed.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class ZimPresenceTest {

    private static InstalledSet box(String... names) {
        InstalledSet.Item[] items = new InstalledSet.Item[names.length];
        for (int i = 0; i < names.length; i++) items[i] = new InstalledSet.Item(names[i], 100L + i);
        return InstalledSet.of(Arrays.asList(items));
    }

    @Test
    public void lineAndVersionOfAName() {
        assertEquals("wikipedia_es_all_maxi", ZimPresence.lineOf("wikipedia_es_all_maxi_2027-01.zim"));
        assertEquals("2027-01", ZimPresence.versionOf("wikipedia_es_all_maxi_2027-01.zim"));
        assertEquals("2024-12-05", ZimPresence.versionOf("x_en_all_2024-12-05.zim"));
        // A blank language column still makes a name (freecodecamp_ua_all_2026-05.zim).
        assertEquals("freecodecamp_ua_all", ZimPresence.lineOf("freecodecamp_ua_all_2026-05.zim"));
        assertNull(ZimPresence.lineOf("k2go_welcome.zim"));
        assertNull(ZimPresence.lineOf(null));
    }

    @Test
    public void aFailedReadIsUnknownNeverAbsent() {
        ZimPresence p = ZimPresence.of("a_en_all_2027-01.zim", InstalledSet.unknown());
        assertEquals(ZimPresence.State.UNKNOWN, p.state());
        assertTrue(p.canPick());
        assertTrue(p.otherVersions().isEmpty());
    }

    @Test
    public void theExactFileIsOnDevice() {
        ZimPresence p = ZimPresence.of("a_en_all_2027-01.zim", box("a_en_all_2027-01.zim"));
        assertEquals(ZimPresence.State.ON_DEVICE, p.state());
        assertFalse(p.canPick());
        assertTrue(p.otherVersions().isEmpty());
    }

    @Test
    public void anOlderVersionShowsAsASubRowAndTheNewOneCanBePicked() {
        ZimPresence p = ZimPresence.of("a_en_all_2027-01.zim",
                box("a_en_all_2026-11.zim", "b_en_all_2026-11.zim", "a_en_all_2025-06.zim"));
        assertEquals(ZimPresence.State.ABSENT, p.state());
        assertTrue(p.canPick());
        List<InstalledSet.Item> o = p.otherVersions();
        assertEquals(2, o.size());
        assertEquals("a_en_all_2026-11.zim", o.get(0).name);
        assertEquals("a_en_all_2025-06.zim", o.get(1).name);
    }

    @Test
    public void aNewerVersionOnTheDeviceBlocksTheOlderCatalogFile() {
        ZimPresence p = ZimPresence.of("a_en_all_2026-11.zim", box("a_en_all_2027-03.zim"));
        assertEquals(ZimPresence.State.NEWER_ON_DEVICE, p.state());
        assertFalse(p.canPick());
        assertEquals("a_en_all_2027-03.zim", p.otherVersions().get(0).name);
    }

    @Test
    public void theExactFileAndAnOlderOneBothShow() {
        ZimPresence p = ZimPresence.of("a_en_all_2027-01.zim", box("a_en_all_2027-01.zim", "a_en_all_2026-01.zim"));
        assertEquals(ZimPresence.State.ON_DEVICE, p.state());
        assertEquals(1, p.otherVersions().size());
    }

    @Test
    public void aLineIsTheWholeNameNotAPrefix() {
        // "wikipedia_en_all" must not match "wikipedia_en_all_maxi".
        ZimPresence p = ZimPresence.of("wikipedia_en_all_2027-01.zim", box("wikipedia_en_all_maxi_2026-01.zim"));
        assertEquals(ZimPresence.State.ABSENT, p.state());
        assertTrue(p.otherVersions().isEmpty());
    }

    @Test
    public void anEmptyKnownSetIsAbsent() {
        assertEquals(ZimPresence.State.ABSENT, ZimPresence.of("a_en_all_2027-01.zim", InstalledSet.empty()).state());
    }
}
