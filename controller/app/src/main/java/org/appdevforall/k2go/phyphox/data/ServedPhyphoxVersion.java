/*
 * ============================================================================
 * Name        : ServedPhyphoxVersion.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-668. Reads the version of the phyphox APK that the box serves, from the
 *               files/version.json in the served folder. It is the one source: the role and the
 *               "Update phyphox" job write it together with the APK.
 * ============================================================================
 */
package org.appdevforall.k2go.phyphox.data;

import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import org.appdevforall.k2go.config.BoxEndpoints;
import org.appdevforall.k2go.phyphox.domain.PhyphoxVersionLabel;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class ServedPhyphoxVersion {

    private ServedPhyphoxVersion() {}

    private static final String URL_PATH = BoxEndpoints.BASE + "/phyphox/files/version.json";
    /** The file is about 300 bytes; a bigger answer is not this file. */
    private static final int MAX_BYTES = 16 * 1024;

    /** The served version, or null when the box does not answer or serves no valid file. Blocks. */
    @WorkerThread
    @Nullable
    public static String read() {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(URL_PATH).openConnection();
            c.setUseCaches(false);
            c.setConnectTimeout(4000);
            c.setReadTimeout(8000);
            if (c.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                int n;
                while ((n = in.read(chunk)) > 0) {
                    buf.write(chunk, 0, n);
                    if (buf.size() > MAX_BYTES) return null;
                }
                JSONObject j = new JSONObject(buf.toString(StandardCharsets.UTF_8.name()));
                Object v = j.opt("version");   // optString turns a JSON null into the text "null"
                return v instanceof String ? PhyphoxVersionLabel.of((String) v) : null;
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
