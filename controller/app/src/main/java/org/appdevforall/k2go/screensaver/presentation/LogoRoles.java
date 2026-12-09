/*
 * ============================================================================
 * Name        : LogoRoles.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. Gives each path of the app logo (splash_logo.xml) its role in the line
 *               drawing, from its fill colour and its order. The logo file stays the one source of
 *               the shape. Pure Java, so the JVM tests cover it.
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.presentation;

/**
 * Rule, for the order of splash_logo.xml: the first path is the phone body and gives the frame colour.
 * Another path in the frame colour is the camera notch. The first white path is the screen edge; the
 * other white paths are the camera and the buttons. All other paths are the head.
 */
final class LogoRoles {

    static final int FRAME = 0;
    static final int NOTCH = 1;
    static final int DETAIL = 2;
    static final int HEAD = 3;

    private static final int WHITE = 0xFFFFFFFF;

    private LogoRoles() {}

    static int[] roles(int[] fillColors) {
        int[] out = new int[fillColors.length];
        boolean screenSeen = false;
        for (int i = 0; i < fillColors.length; i++) {
            int c = fillColors[i];
            if (i == 0) out[i] = FRAME;
            else if (c == fillColors[0]) out[i] = NOTCH;
            else if (c == WHITE && !screenSeen) { out[i] = FRAME; screenSeen = true; }
            else if (c == WHITE) out[i] = DETAIL;
            else out[i] = HEAD;
        }
        return out;
    }

    /** When a line of this role draws, as {start, duration} in fractions of the logo time. The frame
     *  and the head draw first; the notch, then the details one after the other, close the drawing. */
    static float[] timing(int role, int detailIndex) {
        switch (role) {
            case NOTCH: return new float[] {0.55f, 0.3f};
            case DETAIL: return new float[] {0.7f + 0.05f * detailIndex, 0.18f};
            default: return new float[] {0f, 1f};
        }
    }
}
