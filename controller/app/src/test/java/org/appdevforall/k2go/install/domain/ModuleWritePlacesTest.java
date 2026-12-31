package org.appdevforall.k2go.install.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.appdevforall.k2go.redesign.ModuleCards;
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
        for (ModuleCards.Card card : ModuleCards.all()) {
            assertTrue(card.module.yamlBaseKey, ModuleWritePlaces.of(card.module.yamlBaseKey).containsAll(tools));
        }
    }

    /** A new module must get its folder here, or the watch can kill its healthy install. */
    @Test
    public void everyModuleOfTheAppIsListed() {
        for (ModuleCards.Card card : ModuleCards.all()) {
            assertTrue(card.module.yamlBaseKey, ModuleWritePlaces.knows(card.module.yamlBaseKey));
        }
        assertFalse(ModuleWritePlaces.knows("a_new_module"));
        assertFalse(ModuleWritePlaces.knows(null));
    }

    /** tmpu4n_9x2e: the file that pip was writing when the watch killed the install. */
    @Test
    public void onlyThePipFilesOfTmpCount() {
        assertTrue(ModuleWritePlaces.isInstallTmp("pip-unpack-ab12"));
        assertTrue(ModuleWritePlaces.isInstallTmp("tmpu4n_9x2e"));
        assertFalse(ModuleWritePlaces.isInstallTmp("pymp-z0q7g32l"));
        assertFalse(ModuleWritePlaces.isInstallTmp("proot-7500-Ab12Cd"));
        assertFalse(ModuleWritePlaces.isInstallTmp("sess_0123"));
    }

    @Test
    public void aModuleKeepsItsOwnFolder() {
        assertTrue(ModuleWritePlaces.of("maps").contains("library/downloads/maps"));
        assertTrue(ModuleWritePlaces.of("maps").contains("library/www/maps"));
        assertTrue(ModuleWritePlaces.of("kolibri").contains("library/kolibri"));
        assertTrue(ModuleWritePlaces.of("matomo").contains("library/www/matomo"));
        assertTrue(ModuleWritePlaces.of("forgejo").contains("library/forgejo"));
        assertTrue(ModuleWritePlaces.of("code_addons").contains("library/www/code-addons"));
    }

    /** K2GO-682: the code mirrors write the new tree into the ".new" stage before the swap. */
    @Test
    public void theCodeMirrorsAreWatchedInTheirStage() {
        assertTrue(ModuleWritePlaces.of("code_addons").contains("library/www/code-addons.new"));
        assertTrue(ModuleWritePlaces.of("code_assets").contains("library/www/code-assets.new"));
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
