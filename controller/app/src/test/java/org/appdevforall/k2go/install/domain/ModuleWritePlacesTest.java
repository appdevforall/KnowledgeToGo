package org.appdevforall.k2go.install.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;

public class ModuleWritePlacesTest {

    /** The Books reader install ran apt and pipx for 6 minutes, and the watch saw no growth. */
    @Test
    public void booksReaderCoversAptAndPipx() {
        List<String> places = ModuleWritePlaces.of("calibreweb");
        assertTrue(places.contains("var/cache/apt"));
        assertTrue(places.contains("var/lib/dpkg"));
        assertTrue(places.contains("root/.cache"));
        assertTrue(places.contains("root/.local"));
        assertTrue(places.contains("usr/local/calibre-web-py3"));
    }

    @Test
    public void everyModuleCoversTheSharedTools() {
        List<String> tools = ModuleWritePlaces.of(null);
        for (String key : new String[]{"kolibri", "calibreweb", "kiwix", "code", "code_addons",
                "code_assets", "forgejo", "matomo", "maps", "a_new_module"}) {
            assertTrue(key, ModuleWritePlaces.of(key).containsAll(tools));
        }
    }

    @Test
    public void aModuleKeepsItsOwnFolder() {
        assertTrue(ModuleWritePlaces.of("maps").contains("library/downloads/maps"));
        assertTrue(ModuleWritePlaces.of("matomo").contains("library/www/matomo"));
        assertTrue(ModuleWritePlaces.of("forgejo").contains("library/forgejo"));
        assertTrue(ModuleWritePlaces.of("code_addons").contains("library/www/code-addons"));
    }

    /** The services write to /var/log all the time: that growth would hide a real hang. */
    @Test
    public void noPlaceThatTheServicesWriteTo() {
        for (String p : ModuleWritePlaces.of("maps")) {
            assertFalse(p, p.startsWith("var/log"));
            assertFalse("relative to the rootfs: " + p, p.startsWith("/"));
        }
    }

    @Test
    public void noPlaceCountsTwice() {
        List<String> places = ModuleWritePlaces.of("calibreweb");
        assertEquals(places.size(), new HashSet<>(places).size());
    }
}
