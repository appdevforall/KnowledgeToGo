/*
 * ============================================================================
 * Name        : LocalRootfsMirror.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The one reader of the local rootfs mirror marker. An expert
 *               tool: no screen sets it (controller/docs/LOCAL_ROOTFS_MIRROR.md).
 * ============================================================================
 */
package org.appdevforall.k2go.rootfs.data;

import android.content.Context;
import android.util.Log;

import org.appdevforall.k2go.rootfs.domain.LocalMirrorUrl;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * A developer or an integrator points a phone at a LAN copy of the rootfs files with a marker file
 * in filesDir, the HOME of the app terminal before {@code iiab -l}:
 * {@code echo http://192.168.1.100:8080/rootfs > ~/enable-local-rootfs}. The app never creates it.
 * Next to the {@code enable-rootfs-dev} channel marker (RootfsCatalog), and they combine.
 *
 * <p>Every build reads it, like the terminal that writes it. The mirror is plain HTTP, so the
 * download from it must pass the signed meta4 gate in Aria2Manager; this reader only gives the
 * base. The file is read on each call: it is the one source of the choice, and the app keeps no
 * copy. Android backup, device transfer and Clone do not copy filesDir, so the marker stays on the
 * phone where it was written.
 */
public final class LocalRootfsMirror {

    private static final String TAG = "LocalRootfsMirror";
    static final String MARKER = "enable-local-rootfs";
    private static final int MAX_BYTES = 1024;

    private LocalRootfsMirror() {}

    /** The mirror base URL without a trailing slash, or null: no marker, or a bad value. */
    public static String base(Context context) {
        if (context == null) {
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
