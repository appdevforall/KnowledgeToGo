/*
 * ============================================================================
 * Name        : QrCodec.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Single QR-bitmap encoder for the Share feature — the one copy of
 *               the ZXing QRCodeWriter -> Bitmap conversion previously duplicated
 *               in SyncHandshakeHelper and QrActivity (tech-debt EX3). Output is
 *               unchanged (RGB_565, black/white). Share-export, S14 step 3.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.transport;

import android.graphics.Bitmap;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.util.EnumMap;
import java.util.Map;

public final class QrCodec {

    private QrCodec() {
    }

    /**
     * Encodes {@code data} as a square QR bitmap of {@code size} px; null on failure.
     * K2GO-634: the bitmap is written in one call from one pixel array (QrPixels). One
     * Bitmap.setPixel call per pixel blocked the main thread for seconds on Connect.
     */
    public static Bitmap encode(String data, int size) {
        try {
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.MARGIN, 0);
            BitMatrix modules = new QRCodeWriter().encode(data, BarcodeFormat.QR_CODE, 0, 0, hints);
            QrPixels.Image image = QrPixels.render(modules, size);
            return Bitmap.createBitmap(image.pixels, image.side, image.side, Bitmap.Config.RGB_565);
        } catch (Exception e) {
            return null;
        }
    }
}
