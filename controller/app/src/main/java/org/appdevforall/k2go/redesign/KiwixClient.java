/*
 * ============================================================================
 * Name        : KiwixClient.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-5004. App-side client for the dashboard's Kiwix ZIM-management REST endpoints:
 *                 GET  /api/kiwix/library        -> installed ZIMs [{ name, bytes, mtime }, ...]
 *                 POST /api/kiwix/delete {name}  -> { ok } (unlink + rebuild the Kiwix index)
 *               Mirrors BooksClient/MapsRegionClient: short, stateless calls off the main thread with
 *               results posted back to the UI. Only reachable on-device (localhost); the box denies
 *               /api to remote clients. The ZIM download itself stays a durable job (KiwixDownload).
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.os.Handler;
import android.os.Looper;

import org.appdevforall.k2go.config.BoxEndpoints;
import org.appdevforall.k2go.util.AppExecutors;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class KiwixClient {
    private KiwixClient() {}

    private static final String BASE = BoxEndpoints.API + "/kiwix";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface ArrayCb { void onOk(JSONArray rows); void onErr(String message); }
    /** {@code deferred} = the file was removed but the reindex was skipped (a download is in
     *  progress); kiwix-serve reflects it after that download's own reindex. */
    public interface OkCb { void onOk(boolean deferred); void onErr(String message); }

    /** The ZIMs currently installed on the box (rows: { name, bytes, mtime }), newest first. */
    public static void library(ArrayCb cb) {
        AppExecutors.get().io().execute(() -> {
            try {
                JSONArray a = new JSONArray(httpGet(BASE + "/library"));
                MAIN.post(() -> cb.onOk(a));
            } catch (Exception e) {
                MAIN.post(() -> cb.onErr("couldn't reach the content service"));
            }
        });
    }

    /** K2GO-678: the same list, read on the calling thread (off the main thread). Throws when the box
     *  does not answer, so the caller can tell "not known" from "nothing installed". */
    public static JSONArray libraryNow() throws Exception {
        return new JSONArray(httpGet(BASE + "/library"));
    }

    /** K2GO-678: the incomplete ZIM downloads of the box (rows: { name, bytes, jobId, phase, percent }).
     *  Null from a box older than dash-node 1.7.2: it has no partial folder, and its half files are
     *  in the content folder, where they look complete. */
    public static JSONArray partialsNow() throws Exception {
        try {
            return new JSONArray(httpGet(BASE + "/partials"));
        } catch (Exception e) {
            if (String.valueOf(e.getMessage()).startsWith("HTTP 404")) return null;
            throw e;
        }
    }

    /** K2GO-678: stop the download of one incomplete ZIM and remove it. Returns the server answer. */
    public static JSONObject deletePartialNow(String name) throws Exception {
        String resp = httpPostJson(BASE + "/partials/delete", new JSONObject().put("name", name));
        return resp.isEmpty() ? new JSONObject() : new JSONObject(resp);
    }

    /** Delete one installed ZIM by its file name (e.g. "wikipedia_en_all_maxi_2024-01.zim").
     *  The server removes the file and rebuilds the Kiwix index; this returns when that completes. */
    public static void delete(String name, OkCb cb) {
        AppExecutors.get().io().execute(() -> {
            try {
                String resp = httpPostJson(BASE + "/delete", new JSONObject().put("name", name));
                final boolean deferred = !resp.isEmpty() && new JSONObject(resp).optBoolean("deferred", false);
                MAIN.post(() -> cb.onOk(deferred));
            } catch (Exception e) {
                MAIN.post(() -> cb.onErr("delete failed"));
            }
        });
    }

    private static String httpGet(String urlStr) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            c.setUseCaches(false);
            c.setConnectTimeout(5000);
            c.setReadTimeout(8000);
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            String text = readAll(code >= 200 && code < 400 ? c.getInputStream() : c.getErrorStream());
            if (code < 200 || code >= 400) throw new Exception("HTTP " + code + ": " + text);
            return text.isEmpty() ? "[]" : text;
        } finally {
            c.disconnect();
        }
    }

    /** POST a JSON body and return the response text (for reading fields like {@code deferred}). */
    private static String httpPostJson(String urlStr, JSONObject body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            c.setUseCaches(false);
            c.setConnectTimeout(5000);
            // The delete rebuilds the Kiwix index server-side; give it room.
            c.setReadTimeout(60000);
            c.setRequestMethod("POST");
            c.setRequestProperty("Accept", "application/json");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = c.getOutputStream()) { os.write(payload); }
            int code = c.getResponseCode();
            String text = readAll(code >= 200 && code < 400 ? c.getInputStream() : c.getErrorStream());
            if (code < 200 || code >= 400) throw new Exception("HTTP " + code + ": " + text);
            return text;
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int n;
        while ((n = is.read(chunk)) != -1) buf.write(chunk, 0, n);
        is.close();
        return buf.toString(StandardCharsets.UTF_8.name());
    }
}
