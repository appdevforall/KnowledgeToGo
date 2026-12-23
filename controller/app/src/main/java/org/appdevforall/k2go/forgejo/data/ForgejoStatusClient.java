/*
 * ============================================================================
 * Name        : ForgejoStatusClient.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-422. App-side client of the dash-node Forgejo status endpoint
 *               (static/dashboard GET /k2go-api/forgejo/status, dash-node 1.3.6).
 *               Read-only: it tells the module detail whether to offer "Install
 *               repos", show the repos as present, or block (an admin exists that
 *               K2Go cannot authenticate). The box does the work over its own API,
 *               so this is a plain HTTP GET the app runs on an IO thread.
 * ============================================================================
 */
package org.appdevforall.k2go.forgejo.data;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.appdevforall.k2go.config.BoxEndpoints;
import org.appdevforall.k2go.forgejo.domain.RepoOffer;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Asks the box what K2Go can do with the Forgejo repos. {@link #fetch()} BLOCKS (one HTTP GET), so
 *  callers run it off the main thread. */
public final class ForgejoStatusClient {

    private static final String STATUS_URL = BoxEndpoints.API + "/forgejo/status";

    /** The box waits up to 60 s for Forgejo to check the password, then up to 8 s for the admin
     *  account (forgejo.session.ts). */
    private static final int READ_TIMEOUT_MS = 75_000;

    @NonNull
    public RepoOffer fetch() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(STATUS_URL).openConnection();
            c.setUseCaches(false);
            c.setConnectTimeout(4000);
            c.setReadTimeout(READ_TIMEOUT_MS);
            c.setRequestMethod("GET");
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            boolean ok = code >= 200 && code < 300;
            String text = readAll(ok ? c.getInputStream() : c.getErrorStream());
            c.disconnect();
            if (code == 404) return RepoOffer.NOT_SUPPORTED;   // a dash-node before 1.3.6
            if (!ok) return RepoOffer.NO_ANSWER;
            JSONObject j = new JSONObject(text);
            JSONArray repos = j.optJSONArray("repos");
            return RepoOffer.of(
                    j.optBoolean("reachable", false),
                    j.optBoolean("manageable", false),
                    repos != null ? repos.length() : 0);
        } catch (Exception e) {
            return RepoOffer.NO_ANSWER;
        }
    }

    private static String readAll(@Nullable InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int n;
        while ((n = is.read(chunk)) != -1) buf.write(chunk, 0, n);
        is.close();
        return buf.toString(StandardCharsets.UTF_8.name());
    }
}
