/*
 * ============================================================================
 * Name        : TarballProbe.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Asks a server for one byte of the rootfs tarball: is it there,
 *               with the size that the .meta4 names?
 * ============================================================================
 */
package org.appdevforall.k2go.download.data;

import java.net.HttpURLConnection;
import java.net.URL;

/**
 * A cheap look at the tarball before a reinstall wipes the system. It finds a missing or cut file.
 * It does not read the content: only the full download finds damaged bytes.
 */
public final class TarballProbe {

    private static final int TIMEOUT_MS = 10000;

    private TarballProbe() {}

    /** True when {@code fileUrl} answers and does not state a size other than {@code expectedSize}. */
    public static boolean served(String fileUrl, long expectedSize) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(fileUrl).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", "K2Go");
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("Range", "bytes=0-0");
            return matches(conn.getResponseCode(), conn.getHeaderField("Content-Range"),
                    conn.getHeaderField("Content-Length"), expectedSize);
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 206 gives the size in "Content-Range: bytes 0-0/SIZE"; 200 gives it in Content-Length. */
    static boolean matches(int status, String contentRange, String contentLength, long expectedSize) {
        String size;
        if (status == HttpURLConnection.HTTP_PARTIAL) {
            size = contentRange == null ? null : contentRange.substring(contentRange.lastIndexOf('/') + 1);
        } else if (status == HttpURLConnection.HTTP_OK) {
            size = contentLength;
        } else {
            return false;
        }
        try {
            return Long.parseLong(size.trim()) == expectedSize;
        } catch (NumberFormatException | NullPointerException e) {
            return true;   // no size given ("*", or no header): the download checks it
        }
    }
}
