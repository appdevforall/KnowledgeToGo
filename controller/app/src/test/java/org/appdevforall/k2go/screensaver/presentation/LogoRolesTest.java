package org.appdevforall.k2go.screensaver.presentation;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class LogoRolesTest {

    private static final int BLUE = 0xFF233490, WHITE = 0xFFFFFFFF, GREEN = 0xFF00BE00;

    @Test
    public void rolesOfTheAppLogoInItsFileOrder() {
        // body, screen, notch, square, triangle, camera, home, head, brain, spark (splash_logo.xml)
        int[] colors = {BLUE, WHITE, BLUE, WHITE, WHITE, WHITE, WHITE, GREEN, GREEN, GREEN};
        int[] expected = {
                LogoRoles.FRAME, LogoRoles.FRAME, LogoRoles.NOTCH,
                LogoRoles.DETAIL, LogoRoles.DETAIL, LogoRoles.DETAIL, LogoRoles.DETAIL,
                LogoRoles.HEAD, LogoRoles.HEAD, LogoRoles.HEAD};
        assertArrayEquals(expected, LogoRoles.roles(colors));
    }

    @Test
    public void theFrameAndTheHeadDrawForTheWholeLogoTime() {
        assertArrayEquals(new float[] {0f, 1f}, LogoRoles.timing(LogoRoles.FRAME, 0), 0f);
        assertArrayEquals(new float[] {0f, 1f}, LogoRoles.timing(LogoRoles.HEAD, 0), 0f);
    }

    @Test
    public void theDetailsDrawOneAfterTheOther() {
        float first = LogoRoles.timing(LogoRoles.DETAIL, 0)[0];
        float second = LogoRoles.timing(LogoRoles.DETAIL, 1)[0];
        assertArrayEquals(new float[] {0.7f, 0.18f}, LogoRoles.timing(LogoRoles.DETAIL, 0), 0f);
        org.junit.Assert.assertTrue(second > first);
    }
}
