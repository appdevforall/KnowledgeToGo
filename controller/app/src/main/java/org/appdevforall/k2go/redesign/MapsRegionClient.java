/*
 * ============================================================================
 * Name        : MapsRegionClient.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-4879. App-side client for in-app FQR (Full-Quality Region) maps, talking to
 *               the durable REST job engine on the box via BoxEndpoints.API (nginx :8085 /k2go-api
 *               -> Node :4000 /api; the paths below are the Node routes that base resolves to).
 *               Mirrors RestContentClient (start a job, then POLL its structured status ~1s), but
 *               for the maps contract added in static/dashboard/routes.ts:
 *                 POST /api/maps/estimate {box}              -> { transfer, archive, free, free_after }
 *                 POST /api/maps/download {items:[{name,box}]} -> { id, ... }
 *                 GET  /api/maps/jobs/:id                    -> { phase, percent, detail, error }
 *                 POST /api/maps/jobs/:id/cancel             -> { ok:true }
 *                 POST /api/maps/jobs/:id/{pause,resume}     -> { ok:true } | 409  (ADFA-4894)
 *               phase is one of: queued|downloading|indexing|processing|paused|done|error|canceled.
 *               Only reachable on-device (localhost); the box denies /api to remote clients.
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;

import org.appdevforall.k2go.config.BoxEndpoints;
import org.appdevforall.k2go.util.AppExecutors;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.function.Consumer;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class MapsRegionClient {

    /** Size estimate (bytes) for the consent step. */
    public interface EstimateListener {
        void onEstimate(long transfer, long archive, long free, long freeAfter);
        /** K2GO-583: the region overlaps a downloaded region; a retry cannot help. */
        void onOverlap();
        void onError(String message);
    }

    /** Region download progress (single durable job). */
    public interface DownloadListener {
        // percent may be -1 (indeterminate); speed 0 and etaSeconds -1 when unknown. K2GO-317: eta.
        void onProgress(int percent, long speedBytesPerSec, int etaSeconds);
        void onDone();
        void onError(String message);
        /** ADFA-4894: the job is paused (partial kept on the box); resume() continues it. Default
         *  no-op so existing callers keep compiling; the overlay overrides it to show the control. */
        default void onPaused(int percent) {}
    }

    private static final String BASE = BoxEndpoints.API + "/maps";
    private static final long POLL_MS = 1000L;
    private static final int MAX_POLL_ERRORS = 10;

    private final Handler main = new Handler(Looper.getMainLooper());
    private DownloadListener dl;
    private volatile String jobId;
    private volatile boolean finished = false;
    private int pollErrors = 0;

    private final Runnable pollTask = () -> AppExecutors.get().io().execute(this::pollOnce);

    /** Ask the server for the region's download/disk size + free space (drives the consent sheet). */
    public void estimate(@NonNull String box, @NonNull EstimateListener l) {
        AppExecutors.get().io().execute(() -> {
            try {
                JSONObject resp = httpJson("POST", BASE + "/estimate", new JSONObject().put("box", box));
                final long t = resp.optLong("transfer", 0), a = resp.optLong("archive", 0),
                        f = resp.optLong("free", 0), fa = resp.optLong("free_after", 0);
                main.post(() -> l.onEstimate(t, a, f, fa));
            } catch (Exception e) {
                final String m = e.getMessage();
                if (isOverlap(m)) main.post(l::onOverlap);
                else main.post(() -> l.onError(m));
            }
        });
    }

    /** Start the region download and poll it to completion. estBytes is the consent-step size estimate; the
     *  server uses it to drive the overall percent and ETA from cumulative bytes (K2GO-317). 0 = unknown. */
    public void download(@NonNull String name, @NonNull String box, long estBytes, @NonNull DownloadListener l) {
        this.dl = l;
        this.finished = false;
        this.pollErrors = 0;
        AppExecutors.get().io().execute(() -> {
            try {
                JSONObject item = new JSONObject().put("name", name).put("box", box);
                if (estBytes > 0) item.put("est", estBytes);   // K2GO-317: total-bytes estimate for overall %/ETA
                JSONObject body = new JSONObject().put("items", new JSONArray().put(item));
                JSONObject resp = httpJson("POST", BASE + "/download", body);
                String id = resp.optString("id", "");
                if (id.isEmpty()) { fail("the maps service did not start the download"); return; }
                jobId = id;
                main.postDelayed(pollTask, POLL_MS);
            } catch (Exception e) {
                fail("couldn't reach the maps service");
            }
        });
    }

    private void pollOnce() {
        if (finished) return;
        try {
            JSONObject j = httpJson("GET", BASE + "/jobs/" + jobId, null);
            pollErrors = 0;
            String phase = j.optString("phase", "");
            int percent = j.optInt("percent", -1);
            String error = j.isNull("error") ? null : j.optString("error", null);
            switch (phase) {
                case "done":
                    done();
                    return;
                case "error":
                    fail(error != null ? error : "download failed");
                    return;
                case "canceled":
                    fail("canceled");
                    return;
                case "paused": {   // ADFA-4894: stopped-but-resumable; report it and keep polling
                    final int pp = percent;
                    deliver(l -> l.onPaused(pp));
                    break;
                }
                default: {   // queued / downloading / processing: report progress if known
                    final int p = percent;
                    final long sp = j.optLong("speed", 0L);
                    final int eta = j.optInt("eta", -1);   // K2GO-317: seconds remaining, -1 unknown
                    deliver(l -> l.onProgress(p, sp, eta));
                }
            }
            main.postDelayed(pollTask, POLL_MS);
        } catch (Exception e) {
            if (++pollErrors > MAX_POLL_ERRORS) { fail("lost contact with the maps service"); return; }
            main.postDelayed(pollTask, POLL_MS);
        }
    }

    /** K2GO-566: the downloaded regions, listed by dash-node from the <name>.fqr dirs (GET /maps/regions). */
    public interface RegionsListener {
        void onRegions(JSONObject regions);   // { "<name>": { ui_bounds:[...], ... }, ... }
        void onError(String message);
    }

    public void listRegions(@NonNull RegionsListener l) {
        AppExecutors.get().io().execute(() -> {
            try {
                JSONObject j = httpJson("GET", BoxEndpoints.API + "/maps/regions", null);
                JSONObject regions = j.optJSONObject("regions");
                final JSONObject out = regions != null ? regions : new JSONObject();
                main.post(() -> l.onRegions(out));
            } catch (Exception e) {
                main.post(() -> l.onError("couldn't read the downloaded regions"));
            }
        });
    }

    /** Delete a downloaded region (tile-extract.py delete + update-json, server-side). */
    public interface DeleteListener {
        void onOk();
        void onError(String message);
    }

    public void deleteRegion(@NonNull String name, @NonNull DeleteListener l) {
        AppExecutors.get().io().execute(() -> {
            try {
                httpJson("POST", BASE + "/delete", new JSONObject().put("name", name));
                main.post(l::onOk);
            } catch (Exception e) {
                if (deletedOnBox(readRegionsOrNull(), name)) main.post(l::onOk);
                else main.post(() -> l.onError("delete failed"));
            }
        });
    }

    /** K2GO-672: the region list of the box is the one source. A delete call that failed counts as done
     *  when the box no longer lists the region; a list that cannot be read proves nothing. */
    static boolean deletedOnBox(JSONObject regions, String name) {
        return regions != null && !regions.has(name);
    }

    private static JSONObject readRegionsOrNull() {
        try {
            return httpJson("GET", BoxEndpoints.API + "/maps/regions", null).optJSONObject("regions");
        } catch (Exception e) {
            return null;
        }
    }

    /** Stop polling locally and release the listener WITHOUT canceling the server job. Used when the
     *  UI goes away but the durable download should keep running on the box. */
    public void stopPolling() {
        finished = true;
        teardown();
        dl = null;
    }

    /** Best-effort cancel of the in-flight download. */
    public void cancel() {
        final String id = jobId;
        if (id != null && !id.isEmpty()) {
            AppExecutors.get().io().execute(() -> {
                try { httpJson("POST", BASE + "/jobs/" + id + "/cancel", null); } catch (Exception ignore) { /* best effort */ }
            });
        }
        teardown();
    }

    /** ADFA-4894: pause the in-flight download (keeps the partial). Polling keeps running, so the
     *  next poll reports 'paused' via onPaused(); resume() picks it back up. */
    public void pause() {
        final String id = jobId;
        if (id == null || id.isEmpty()) return;
        AppExecutors.get().io().execute(() -> {
            try { httpJson("POST", BASE + "/jobs/" + id + "/pause", null); } catch (Exception ignore) { /* best effort */ }
        });
    }

    /** ADFA-4894: resume a paused download; the server continues it from its on-disk checkpoint
     *  (K2GO-317: the pmtiles resume journal), and the poll reports progress again via onProgress(). */
    public void resume() {
        final String id = jobId;
        if (id == null || id.isEmpty()) return;
        AppExecutors.get().io().execute(() -> {
            try { httpJson("POST", BASE + "/jobs/" + id + "/resume", null); } catch (Exception ignore) { /* best effort */ }
        });
    }

    private void done() {
        if (finished) return;
        finished = true;
        final DownloadListener l = dl;
        teardown();
        if (l != null) main.post(l::onDone);
    }

    private void fail(String message) {
        if (finished) return;
        finished = true;
        final DownloadListener l = dl;
        teardown();
        if (l != null) main.post(() -> l.onError(message));
    }

    private void teardown() { main.removeCallbacks(pollTask); }

    // K2GO-582: read the listener on the main thread, when the update runs. stopPolling() (also main)
    // may clear it between the poll and this post; a check on the poll thread would be stale.
    private void deliver(Consumer<DownloadListener> c) {
        main.post(() -> {
            DownloadListener l = dl;
            if (l != null && !finished) c.accept(l);
        });
    }

    /** K2GO-583: the estimate failed because the box overlaps a downloaded region. Read the text, not the
     *  status: the box answers "overlaps an existing region" (static/dashboard/routes.ts /maps/estimate),
     *  and other routes use 409 for a busy lock. */
    static boolean isOverlap(String raw) {
        return raw != null && raw.toLowerCase(java.util.Locale.ROOT).contains("overlap");
    }

    // K2GO-672: the box stops a delete after DELETE_TIMEOUT_MS (static/dashboard/sockets/maps.exec.ts);
    // the delete starts a Python program in PRoot (11.6 s on a Nokia 6). Wait past that limit, so the
    // box always gives the result first.
    static final int DELETE_READ_TIMEOUT_MS = 35_000;

    static int readTimeoutMs(String url) {
        // The estimate runs a network dry-run on the server; give it room.
        if (url.endsWith("/estimate")) return 65_000;
        if (url.endsWith("/delete")) return DELETE_READ_TIMEOUT_MS;
        return 5_000;
    }

    private static JSONObject httpJson(String method, String urlStr, JSONObject body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            c.setUseCaches(false);
            c.setConnectTimeout(4000);
            c.setReadTimeout(readTimeoutMs(urlStr));
            c.setRequestMethod(method);
            c.setRequestProperty("Accept", "application/json");
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = c.getOutputStream()) { os.write(payload); }
            }
            int code = c.getResponseCode();
            boolean ok = code >= 200 && code < 400;
            String text = readAll(ok ? c.getInputStream() : c.getErrorStream());
            if (!ok) throw new Exception("HTTP " + code + ": " + text);
            return new JSONObject(text.isEmpty() ? "{}" : text);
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
