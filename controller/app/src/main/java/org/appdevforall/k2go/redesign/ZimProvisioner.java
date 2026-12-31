/*
 * ============================================================================
 * Name        : ZimProvisioner.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : ADFA-4853. Post-install drain of the ZIM/Wikipedia wishlist. Mirrors
 *               BooksProvisioner: once the system is installed and the server is up, it resolves
 *               each banked selector "project|lang|flavour" against the offline catalog
 *               (kiwix_catalog.csv, via KiwixCatalog) into a real ZIM file + label + size, then
 *               hands them to the existing ZimDownloadService (the live REST route, foreground,
 *               per-item retry). ZIM is a LIVE operation (server up), so this must only run when
 *               the server is alive. ADFA-4897: the wishlist is NOT cleared at hand-off; the service
 *               drops each entry only once its item is confirmed done, so a process death re-drains
 *               only what did not finish. Re-entrant: a running session short-circuits drain().
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class ZimProvisioner {
    private ZimProvisioner() {}

    private static final String TAG = "K2Go-Provision";

    /** True when there is a banked ZIM order waiting to be provisioned. */
    public static boolean hasPending(Context ctx) {
        // K2GO-588: a saved order waits while the app is kept offline and the user did not allow it.
        return ZimWishlist.size(ctx) > 0 && org.appdevforall.k2go.networkpolicy.data.OnlineAllowance.allows(ctx, org.appdevforall.k2go.system.domain.ContentType.ZIM.key());
    }

    /** Resolve the wishlist against the offline catalog and hand it to ZimDownloadService.
     *  No-op if empty or a session is already running. Requires the server to be up. */
    public static void drain(Context ctx) {
        // The deferral rule (proot in flight, another stream unfinished) is one source, shared with
        // Books and Kolibri — see ContentAdmission for why each check is there.
        if (!org.appdevforall.k2go.system.data.ContentAdmission.canStart(ctx, org.appdevforall.k2go.system.domain.ContentType.ZIM)) return;
        if (ZimWishlist.size(ctx) == 0) return;
        final Context app = ctx.getApplicationContext();
        // The labels are shown later by the download screens: name the categories now, in the
        // language of this screen (before Android 13 the app context keeps the phone language).
        final KiwixCategories.Names names = KiwixCategories.Names.of(ctx);
        Log.i(TAG, "zim drain: " + ZimWishlist.size(app) + " in wishlist; loading catalog");
        KiwixCatalog.getOrFetch(app, new KiwixCatalog.Listener() {
            @Override public void onReady(JSONObject catalog) { resolveAndStart(app, catalog, names); }
            @Override public void onError(String message) { Log.w(TAG, "zim drain: catalog load failed: " + message); }
        });
    }

    private static void resolveAndStart(Context app, JSONObject catalog, KiwixCategories.Names names) {
        JSONArray order = ZimWishlist.all(app);
        List<String> keys = new ArrayList<>(), files = new ArrayList<>(), labels = new ArrayList<>();
        List<Long> bytes = new ArrayList<>();
        for (int i = 0; i < order.length(); i++) {
            JSONObject o = order.optJSONObject(i);
            if (o == null) continue;
            String key = o.optString("key", "");
            ZimSelection.Item it = ZimSelection.resolve(catalog, key);
            if (it == null) continue;
            // Two keys can name one file: a key saved before the file moved to "medicine" and a new
            // pick of it there. Send the file once and drop the extra key, so it does not come back.
            if (files.contains(it.id)) {
                Log.i(TAG, "zim drain: " + it.id + " is already in this run; dropped a second order for it");
                ZimWishlist.remove(app, key);
                continue;
            }
            keys.add(key);     // wishlist key ("project|lang|flavour") — dropped per-item once done
            files.add(it.id);   // "<mirror dir>/<file>" (ADFA-5042)
            labels.add(ZimItemLabel.of(names, it.project,
                    it.entry.optString("creator"), it.entry.optString("flavour")));
            bytes.add(it.entry.optLong("size", o.optLong("bytes", 0)));
        }
        if (files.isEmpty()) { Log.w(TAG, "zim drain: nothing resolved from wishlist"); ZimWishlist.clear(app); return; }
        long[] b = new long[bytes.size()];
        for (int i = 0; i < b.length; i++) b[i] = bytes.get(i);
        Log.i(TAG, "zim drain: handing " + files.size() + " to ZimDownloadService");
        // ADFA-4897: do NOT clear the wishlist here. The service now drops each item from the wishlist
        // only when it is confirmed DONE (ZimDownloadService.onItemDone), and clears the rest on an
        // explicit Cancel. So a process death mid-download leaves exactly the not-done items banked,
        // and the next drain re-hands them off — no orphaned partial, no re-download of finished items.
        ZimDownloadService.start(app, keys.toArray(new String[0]), files.toArray(new String[0]),
                labels.toArray(new String[0]), b);
    }

    /**
     * K2GO-678: the user deleted the incomplete download of {@code fileName} (Content Manager). Drops each
     * order of that file, or of another version of it, so no drain downloads it again. Call it BEFORE the
     * box delete: a drain between the two would post the file again. Blocking: call it on a worker thread
     * (the catalog answer comes on the main thread).
     */
    public static void dropOrdersFor(Context ctx, String fileName) {
        if (fileName == null || fileName.isEmpty() || ZimWishlist.size(ctx) == 0) return;
        final Context app = ctx.getApplicationContext();
        final JSONObject[] catalog = new JSONObject[1];
        final java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
        KiwixCatalog.getOrFetch(app, new KiwixCatalog.Listener() {
            @Override public void onReady(JSONObject c) { catalog[0] = c; ready.countDown(); }
            @Override public void onError(String message) { ready.countDown(); }
        });
        try {
            ready.await(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (catalog[0] == null) { Log.w(TAG, "zim order of " + fileName + " kept: no catalog"); return; }
        String line = org.appdevforall.k2go.installed.domain.ZimPresence.lineOf(fileName);
        JSONArray order = ZimWishlist.all(app);
        for (int i = 0; i < order.length(); i++) {
            JSONObject o = order.optJSONObject(i);
            String key = o == null ? "" : o.optString("key", "");
            ZimSelection.Item it = ZimSelection.resolve(catalog[0], key);
            if (it == null) continue;
            String file = it.entry.optString("file");
            if (file.equals(fileName)
                    || (line != null && line.equals(org.appdevforall.k2go.installed.domain.ZimPresence.lineOf(file)))) {
                Log.i(TAG, "zim order " + key + " dropped: its download was deleted");
                ZimWishlist.remove(app, key);
            }
        }
    }

    // ADFA-5074: a private label() lived here and a different one lived in the Get More path, so
    // the same ZIM was named one way when it came from the wizard and another from Get More —
    // this one never combined creator and flavour, the other did. Both are now ZimItemLabel,
    // which is pure and has the rules under test. Nothing else about this class changed: it was
    // already the single resolution for a banked order, and Get More now goes through it too
    // instead of keeping a third copy.
}
