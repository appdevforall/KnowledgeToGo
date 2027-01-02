package org.appdevforall.k2go.dependency.domain;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** K2GO-430: the per-module dash-node minimum registry. Pure data, so a plain JVM test. */
public class DashNodeRequirementTest {

    @Test
    public void forgejoRequiresOneSixFive() {
        assertArrayEquals(new int[]{1, 6, 5}, DashNodeRequirement.minFor("forgejo"));
        assertEquals("1.6.5", DashNodeRequirement.minLabel("forgejo"));
    }

    @Test
    public void otherModulesHaveNoHardMinimum() {
        assertNull(DashNodeRequirement.minFor("kiwix"));
        assertNull(DashNodeRequirement.minFor("maps"));
        assertNull(DashNodeRequirement.minLabel("kolibri"));
    }

    @Test
    public void nullOrUnknownKeyIsSafe() {
        assertNull(DashNodeRequirement.minFor(null));
        assertNull(DashNodeRequirement.minLabel(null));
        assertNull(DashNodeRequirement.minFor(""));
    }

    @Test
    public void randomPasswordsRequireOneSixNine() {
        assertArrayEquals(new int[]{1, 6, 9}, DashNodeRequirement.minFor(DashNodeRequirement.RANDOM_PASSWORDS));
        assertEquals("1.6.9", DashNodeRequirement.minLabel("random_passwords"));
    }

    @Test
    public void contentUpdatesRequireTheMirrorFix() {
        assertEquals("1.6.10", DashNodeRequirement.minLabel(DashNodeRequirement.CODE_ADDONS_UPDATE));
        assertEquals("1.6.10", DashNodeRequirement.minLabel(DashNodeRequirement.CODE_ASSETS_UPDATE));
        // The install minimum of the module is a separate key.
        assertEquals("1.7.6", DashNodeRequirement.minLabel("code_addons"));
        assertEquals("1.7.6", DashNodeRequirement.minLabel("code_assets"));
    }

    @Test
    public void phyphoxUpdateRequiresThePhyphoxJob() {
        assertEquals("1.7.6", DashNodeRequirement.minLabel(DashNodeRequirement.PHYPHOX_UPDATE));
        // K2GO-668: the install runs the role from the box clone, which dash-node 1.7.6 links.
        assertEquals("1.7.6", DashNodeRequirement.minLabel("phyphox"));
    }
}
