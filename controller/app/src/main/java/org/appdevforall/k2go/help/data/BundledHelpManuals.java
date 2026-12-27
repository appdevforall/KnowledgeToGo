/*
 * ============================================================================
 * Name        : BundledHelpManuals.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-689. The translated help manuals in the APK, extracted on first use.
 * ============================================================================
 */
package org.appdevforall.k2go.help.data;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.util.Log;

import org.appdevforall.k2go.help.domain.HelpLanguage;
import org.appdevforall.k2go.help.domain.HelpManualSource;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The translated help manuals (K2GO-689). Each language is one {@code assets/help-l10n/<lang>.tar.xz}
 * (about 50 KiB; built by {@code tools/docs/help_l10n.py}). It holds only the translated pages; the
 * skin stays in the English manual ({@code assets/help/}).
 *
 * <p>Android does not extract assets at install time, so the packages stay compressed in the APK.
 * The first time the viewer opens a language, this class extracts that language (about 0.7 MB) to
 * {@code files/help-l10n/<lang>/} with the {@code xz} and {@code tar} that the app already bundles.
 * Only one language is kept on disk: a new language replaces the old one. A stamp of the app
 * install time makes an app update extract the new pages again.
 */
public final class BundledHelpManuals implements HelpManualSource {

    private static final String TAG = "K2Go-HelpL10n";
    static final String ASSET_DIR = "help-l10n";
    private static final String SUFFIX = ".tar.xz";
    private static final String STAMP = ".stamp";
    /** An extraction of about 50 KiB takes milliseconds; this limit only stops a stuck process. */
    private static final long EXTRACT_LIMIT_MS = 20_000;
    private static final Object LOCK = new Object();

    private final Context app;

    public BundledHelpManuals(Context context) {
        this.app = context.getApplicationContext();
    }

    /** The folder that holds the extracted language (one at a time). */
    public static File rootDir(Context context) {
        return new File(context.getFilesDir(), ASSET_DIR);
    }

    @Override
    public List<String> languages() {
        List<String> out = new ArrayList<>();
        try {
            String[] names = app.getAssets().list(ASSET_DIR);
            if (names == null) return out;
            for (String n : names) {
                String name = n.endsWith(SUFFIX) ? n.substring(0, n.length() - SUFFIX.length()) : null;
                if (HelpLanguage.isManualName(name)) {
                    out.add(name);
                }
            }
        } catch (IOException e) {
            Log.w(TAG, "Cannot list " + ASSET_DIR, e);
            return Collections.emptyList();
        }
        Collections.sort(out);
        return out;
    }

    @Override
    public boolean prepare(String language) {
        synchronized (LOCK) {
            File root = rootDir(app);
            File dir = new File(root, language);
            String stamp = installStamp();
            if (stamp.equals(readText(new File(dir, STAMP)))) {
                return true;
            }
            if (!root.isDirectory() && !root.mkdirs()) {
                Log.w(TAG, "Cannot create " + root);
                return false;
            }
            File tmp = new File(root, "." + language + ".tmp");
            deleteTree(tmp);
            if (!tmp.mkdirs() || !extract(ASSET_DIR + "/" + language + SUFFIX, tmp)
                    || !writeText(new File(tmp, STAMP), stamp)) {
                deleteTree(tmp);
                return false;
            }
            File[] old = root.listFiles();
            if (old != null) {
                for (File f : old) {
                    if (!f.equals(tmp)) deleteTree(f);
                }
            }
            boolean ok = tmp.renameTo(dir);
            if (!ok) {
                Log.w(TAG, "Cannot move the extracted manual to " + dir);
                deleteTree(tmp);
            }
            return ok;
        }
    }

    /** Pipe the asset through the bundled {@code xz -d} into {@code tar -x}. */
    private boolean extract(String asset, File dest) {
        File nativeDir = new File(app.getApplicationInfo().nativeLibraryDir);
        File xz = new File(nativeDir, "libxz.so");
        File tar = new File(nativeDir, "libtar.so");
        if (!xz.isFile() || !tar.isFile()) {
            Log.w(TAG, "The bundled xz or tar is missing");
            return false;
        }
        // The paths are app-internal (no quote in them); single quotes keep spaces safe.
        String cmd = "'" + xz.getAbsolutePath() + "' -d -c | '" + tar.getAbsolutePath()
                + "' -xf - -C '" + dest.getAbsolutePath() + "'";
        Process p = null;
        try {
            p = new ProcessBuilder("/system/bin/sh", "-c", cmd).redirectErrorStream(true).start();
            try (InputStream in = app.getAssets().open(asset); OutputStream out = p.getOutputStream()) {
                copy(in, out);
            }
            String output = readAll(p.getInputStream());
            Integer exit = waitFor(p, EXTRACT_LIMIT_MS);
            if (exit == null || exit != 0) {
                Log.w(TAG, "Extract of " + asset + " failed (exit " + exit + "): " + output);
                return false;
            }
            return new File(dest, "index.html").isFile();
        } catch (IOException e) {
            Log.w(TAG, "Extract of " + asset + " failed", e);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (p != null) p.destroy();
        }
    }

    /** The exit value, or null when the process does not end in {@code limitMs}. API 24 safe. */
    private static Integer waitFor(Process p, long limitMs) throws InterruptedException {
        long end = System.currentTimeMillis() + limitMs;
        while (true) {
            try {
                return p.exitValue();
            } catch (IllegalThreadStateException running) {
                if (System.currentTimeMillis() > end) return null;
                Thread.sleep(20);
            }
        }
    }

    private String installStamp() {
        try {
            PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            return pi.lastUpdateTime + ":" + pi.versionName;
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[16 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        copy(in, out);
        return out.toString("UTF-8");
    }

    private static String readText(File f) {
        if (!f.isFile()) return null;
        try (InputStream in = new FileInputStream(f)) {
            return readAll(in);
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean writeText(File f, String text) {
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException e) {
            Log.w(TAG, "Cannot write " + f, e);
            return false;
        }
    }

    private static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteTree(c);
        }
        if (f.exists() && !f.delete()) Log.w(TAG, "Cannot delete " + f);
    }
}
