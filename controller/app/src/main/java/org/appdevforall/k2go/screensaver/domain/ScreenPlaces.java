/*
 * ============================================================================
 * Name        : ScreenPlaces.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. Where the drawing goes in each cycle, so that no pixel stays lit for
 *               long (screen burn-in comes from the same pixels lit for many hours).
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.domain;

/**
 * Rule: the drawing moves to a new place in each cycle. The places come from the R2 low-discrepancy
 * sequence, so they spread evenly over the screen, and they repeat after {@link #COUNT} cycles.
 */
public final class ScreenPlaces {

    public static final int COUNT = 12;

    // R2 sequence constants: 1/g and 1/g^2, where g is the plastic number.
    private static final double A1 = 0.7548776662466927;
    private static final double A2 = 0.5698402909980532;

    // The raw fractions of COUNT places do not reach 0 and 1; they are stretched to span the full
    // free space, so the drawing reaches every edge of the screen over one round of places.
    private static final double[] FX = stretched(A1);
    private static final double[] FY = stretched(A2);

    private ScreenPlaces() {}

    private static double[] stretched(double a) {
        double[] f = new double[COUNT];
        double min = 1.0, max = 0.0;
        for (int i = 0; i < COUNT; i++) {
            f[i] = (0.5 + a * i) % 1.0;
            min = Math.min(min, f[i]);
            max = Math.max(max, f[i]);
        }
        for (int i = 0; i < COUNT; i++) f[i] = (f[i] - min) / (max - min);
        return f;
    }

    /**
     * The top-left corner of the drawing for cycle {@code cycle}, as {x, y}.
     * The box of {@code boxW} x {@code boxH} stays inside the screen with {@code margin} on each side;
     * when the box is larger than the free space, it is centred on that axis.
     */
    public static float[] place(long cycle, float boxW, float boxH, float screenW, float screenH, float margin) {
        int i = (int) Math.floorMod(cycle, (long) COUNT);
        return new float[] {axis(FX[i], boxW, screenW, margin), axis(FY[i], boxH, screenH, margin)};
    }

    private static float axis(double f, float box, float screen, float margin) {
        float free = screen - box - 2f * margin;
        if (free <= 0f) return (screen - box) / 2f;
        return (float) (margin + f * free);
    }
}
