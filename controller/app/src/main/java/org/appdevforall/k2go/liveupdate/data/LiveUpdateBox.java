/*
 * ============================================================================
 * Name        : LiveUpdateBox.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-682. The two box reads of a live update screen: the size of the next update
 *               (GET /<type>/size, before any download) and the log of a running job
 *               (GET /<type>/jobs/<id>/log?since=). Blocking: call them off the main thread.
 * ============================================================================
 */
package org.appdevforall.k2go.liveupdate.data;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.appdevforall.k2go.config.BoxEndpoints;
import org.appdevforall.k2go.liveupdate.domain.UpdateSize;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class LiveUpdateBox {

    private LiveUpdateBox() {}

    /** The box reads the source for the size (a catalog, or one HEAD per changed file), up to 60 s. */
    private static final int SIZE_READ_TIMEOUT_MS = 70_000;
    private static final int LOG_READ_TIMEOUT_MS = 5_000;

    /** The size of the next update; unknown when the box has no size call (below dash-node 1.7.4) or
     *  cannot read the source. */
    @NonNull
    public static UpdateSize size(@NonNull String type) {
        try {
            String body = get(BoxEndpoints.API + "/" + type + "/size", SIZE_READ_TIMEOUT_MS);
            if (body == null) return UpdateSize.unknown();
            JSONObject j = new JSONObject(body);
            if (!j.has("upToDate")) return UpdateSize.unknown();
            return UpdateSize.of(j.getBoolean("upToDate"), j.optLong("bytes", 0L));
        } catch (Exception e) {
            return UpdateSize.unknown();
        }
    }

    /** New log lines of a job from the cursor {@code since}. */
    public static final class LogSlice {
        @NonNull public final String text;
        public final int next;
        LogSlice(@NonNull String text, int next) { this.text = text; this.next = next; }
    }

    /** The log lines after {@code since}, or null when the box does not answer. */
    @Nullable
    public static LogSlice log(@NonNull String type, @NonNull String jobId, int since) {
        try {
            String body = get(BoxEndpoints.API + "/" + type + "/jobs/" + jobId + "/log?since=" + since,
                    LOG_READ_TIMEOUT_MS);
            if (body == null) return null;
            JSONObject j = new JSONObject(body);
            JSONArray lines = j.optJSONArray("lines");
            StringBuilder sb = new StringBuilder();
            if (lines != null) {
                for (int i = 0; i < lines.length(); i++) sb.append(lines.optString(i)).append('\n');
            }
            return new LogSlice(sb.toString(), j.optInt("next", since));
        } catch (Exception e) {
            return null;
        }
    }

    /** The body of a 2xx answer, else null. */
    @Nullable
    private static String get(@NonNull String url, int readTimeoutMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setUseCaches(false);
            c.setConnectTimeout(5_000);
            c.setReadTimeout(readTimeoutMs);
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) return null;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            c.disconnect();
        }
    }
}
