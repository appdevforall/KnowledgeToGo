/*
 * ============================================================================
 * Name        : LocalRootfsMirror.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The one reader of the local rootfs mirror marker. Debug builds
 *               only.
 * ============================================================================
 */
package org.appdevforall.k2go.rootfs.data;

import android.content.Context;
import android.util.Log;

import org.appdevforall.k2go.BuildConfig;
import org.appdevforall.k2go.rootfs.domain.LocalMirrorUrl;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * A developer points a test phone at a LAN copy of the rootfs files with a marker file in
 * filesDir, the HOME of the app terminal before {@code iiab -l}:
 * {@code echo http://192.168.1.100:8080/rootfs > ~/enable-local-rootfs}. The app never creates it.
 * Next to the {@code enable-rootfs-dev} channel marker (RootfsCatalog), and they combine.
 *
 * <p>A release build ignores the file. The mirror is plain HTTP, so the download from it must pass
 * the signed meta4 gate in Aria2Manager; this reader only gives the base. The file is read on each
 * call: it is the one source of the choice, and the app keeps no copy.
 */
public final class LocalRootfsMirror {

    private static final String TAG = "LocalRootfsMirror";
    static final String MARKER = "enable-local-rootfs";
    private static final int MAX_BYTES = 1024;

    private LocalRootfsMirror() {}

    /** The mirror base URL without a trailing slash, or null: release build, no marker, or a bad value. */
    public static String base(Context context) {
        if (!BuildConfig.DEBUG || context == null) {
            return null;
        }
        File marker = new File(context.getFilesDir(), MARKER);
        if (!marker.isFile()) {
            return null;
        }
        if (marker.length() > MAX_BYTES) {
            Log.w(TAG, MARKER + " ignored: larger than " + MAX_BYTES + " bytes");
            return null;
        }
        try (InputStream in = new FileInputStream(marker)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[MAX_BYTES + 1];
            int n;
            while ((n = in.read(chunk)) > 0 && buf.size() <= MAX_BYTES) {
                buf.write(chunk, 0, n);
            }
            String base = LocalMirrorUrl.parse(new String(buf.toByteArray(), StandardCharsets.UTF_8));
            if (base == null) {
                Log.w(TAG, MARKER + " ignored: not a plain http(s) base URL");
            }
            return base;
        } catch (Exception e) {
            Log.w(TAG, MARKER + " not read (" + e.getMessage() + ")");
            return null;
        }
    }
}
