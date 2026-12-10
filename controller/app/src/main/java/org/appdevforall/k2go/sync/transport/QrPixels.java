/*
 * ============================================================================
 * Name        : QrPixels.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-634. Pure Java (no Android): turns the QR modules into one
 *               ARGB pixel array, so QrCodec writes the bitmap in one call. The
 *               layout is the same as ZXing QRCodeWriter at a given size (4-module
 *               quiet zone, whole-number module size, centered).
 * ============================================================================
 */
package org.appdevforall.k2go.sync.transport;

import com.google.zxing.common.BitMatrix;

import java.util.Arrays;

public final class QrPixels {

    /** The quiet zone that QRCodeWriter adds when no margin hint is given. */
    static final int QUIET_ZONE_MODULES = 4;

    static final int BLACK = 0xFF000000;
    static final int WHITE = 0xFFFFFFFF;

    /** A square image: {@code side} x {@code side} pixels, row by row. */
    public static final class Image {
        public final int side;
        public final int[] pixels;

        Image(int side, int[] pixels) {
            this.side = side;
            this.pixels = pixels;
        }
    }

    private QrPixels() {
    }

    /**
     * Draws {@code modules} (one bit per module, no margin) into a square of {@code size} pixels.
     * Each module becomes a block of whole pixels. The work is one fill per module and one copy
     * per pixel row, not one call per pixel.
     */
    public static Image render(BitMatrix modules, int size) {
        int n = modules.getWidth();
        int qrSide = n + 2 * QUIET_ZONE_MODULES;
        int side = Math.max(size, qrSide);
        int multiple = side / qrSide;
        int padding = (side - n * multiple) / 2;

        int[] pixels = new int[side * side];
        Arrays.fill(pixels, WHITE);
        int[] row = new int[side];
        for (int my = 0; my < n; my++) {
            Arrays.fill(row, WHITE);
            for (int mx = 0; mx < n; mx++) {
                if (modules.get(mx, my)) {
                    int x = padding + mx * multiple;
                    Arrays.fill(row, x, x + multiple, BLACK);
                }
            }
            int y = padding + my * multiple;
            for (int k = 0; k < multiple; k++) {
                System.arraycopy(row, 0, pixels, (y + k) * side, side);
            }
        }
        return new Image(side, pixels);
    }
}
