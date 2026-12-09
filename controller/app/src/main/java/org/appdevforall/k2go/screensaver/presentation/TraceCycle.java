/*
 * ============================================================================
 * Name        : TraceCycle.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. The timing of one cycle of the trace animation: the logo outline draws,
 *               the name writes letter by letter and fills, all holds, erases, and the screen stays
 *               black for a short time. Pure Java, so the JVM tests cover it.
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.presentation;

/** All times are in seconds from the start of a cycle. Progress values go from 0 to 1. */
final class TraceCycle {

    static final float LOGO = 5f;
    static final float NAME_START = 3.6f;
    static final float LETTER = 0.7f;
    static final float STAGGER = 0.17f;
    static final float FILL_FADE = 1.2f;
    static final float HOLD_END = 16f;
    static final float ERASE = 4f;
    static final float REST = 2.5f;
    static final float CYCLE = HOLD_END + ERASE + REST;

    private TraceCycle() {}

    static long cycleIndex(double seconds) {
        return (long) Math.floor(seconds / CYCLE);
    }

    /** Seconds since the start of the current cycle. */
    static double phase(double seconds) {
        return seconds - cycleIndex(seconds) * (double) CYCLE;
    }

    static float smooth(double x) {
        if (x <= 0) return 0f;
        if (x >= 1) return 1f;
        return (float) (x * x * (3 - 2 * x));
    }

    /** A logo line that draws from {@code start} to {@code start + dur}, as fractions of {@link #LOGO}. */
    static float logoDrawn(double u, float start, float dur) {
        return smooth((u / LOGO - start) / dur);
    }

    static float logoErased(double u) {
        return smooth((u - HOLD_END) / ERASE);
    }

    static float letterDrawn(double u, int letter) {
        return smooth((u - NAME_START - letter * STAGGER) / LETTER);
    }

    static float letterErased(double u, int letter) {
        return smooth((u - HOLD_END - letter * STAGGER * 0.6) / (ERASE * 0.5));
    }

    /** The fill of a letter comes in after its outline and goes out quickly when it erases. */
    static float letterFill(double u, int letter) {
        float in = smooth((u - NAME_START - letter * STAGGER - LETTER) / FILL_FADE);
        return in * (1f - smooth(letterErased(u, letter) * 2.0));
    }

    /** The end of the drawing part: the last letter has its fill. */
    static double drawEnd(int letters) {
        double name = NAME_START + Math.max(0, letters - 1) * STAGGER + LETTER + FILL_FADE;
        return Math.max(LOGO, name);
    }

    /** True while something on the screen changes; between these parts the image is still. */
    static boolean isAnimating(double u, int letters) {
        return u < drawEnd(letters) || (u >= HOLD_END && u < HOLD_END + ERASE);
    }

    /** Seconds until the image changes again; 0 while it animates. */
    static double secondsUntilNextChange(double u, int letters) {
        if (isAnimating(u, letters)) return 0;
        return u < HOLD_END ? HOLD_END - u : CYCLE - u;
    }

    /** True while the screen is black (after the erase). */
    static boolean isBlank(double u) {
        return u >= HOLD_END + ERASE;
    }
}
