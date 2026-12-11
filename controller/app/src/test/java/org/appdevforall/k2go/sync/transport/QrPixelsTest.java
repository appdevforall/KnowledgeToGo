/*
 * ============================================================================
 * Name        : QrPixelsTest.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-634. JVM tests: QrPixels gives the same pixels as the ZXing
 *               rendering at the requested size, which the old per-pixel loop copied.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.transport;

import static org.junit.Assert.assertEquals;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.util.EnumMap;
import java.util.Map;

import org.junit.Test;

public class QrPixelsTest {

    private static final String[] PAYLOADS = {
            "http://10.0.0.1:8085/",
            "WIFI:T:WPA;S:K2Go-1234;P:abcd efgh;;",
            "{\"h\":\"192.168.49.1\",\"p\":8873,\"u\":\"k2go\",\"pw\":\"0123456789abcdef\",\"sb\":123456789,\"cb\":987654321,\"cid\":\"AB12\"}",
    };

    // Screen sizes: 252, 288, 308 and 320 dp at 1x to 3x, the QrActivity size, and sizes
    // smaller than the QR itself.
    private static final int[] SIZES = {0, 10, 252, 288, 600, 756, 800, 864, 924, 960};

    @Test
    public void samePixelsAsZxingRenderingAtThatSize() throws WriterException {
        for (String payload : PAYLOADS) {
            BitMatrix modules = modules(payload);
            for (int size : SIZES) {
                BitMatrix expected = new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, size, size);
                QrPixels.Image image = QrPixels.render(modules, size);
                String where = "payload " + payload.length() + " chars, size " + size;
                assertEquals(where, expected.getWidth(), image.side);
                assertEquals(where, expected.getHeight(), image.side);
                for (int y = 0; y < image.side; y++) {
                    for (int x = 0; x < image.side; x++) {
                        int want = expected.get(x, y) ? QrPixels.BLACK : QrPixels.WHITE;
                        assertEquals(where + " at " + x + "," + y, want, image.pixels[y * image.side + x]);
                    }
                }
            }
        }
    }

    @Test
    public void sizeSmallerThanTheCodeKeepsOnePixelPerModuleAndTheQuietZone() throws WriterException {
        BitMatrix modules = modules(PAYLOADS[0]);
        QrPixels.Image image = QrPixels.render(modules, 1);
        int quiet = QrPixels.QUIET_ZONE_MODULES;
        assertEquals(modules.getWidth() + 2 * quiet, image.side);
        assertEquals(QrPixels.WHITE, image.pixels[0]);
        // The top-left finder pattern starts right after the quiet zone.
        assertEquals(QrPixels.BLACK, image.pixels[quiet * image.side + quiet]);
    }

    private static BitMatrix modules(String payload) throws WriterException {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.MARGIN, 0);
        return new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 0, 0, hints);
    }
}
