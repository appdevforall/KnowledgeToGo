/*
 * ============================================================================
 * Name        : NoRangeFallback.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : A second way to download the rootfs from a local mirror whose
 *               HTTP server does not send byte ranges.
 * ============================================================================
 */
package org.appdevforall.k2go.download.data;

import java.io.File;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.List;

/**
 * Only for the local rootfs mirror of a debug build (LocalRootfsMirror). A simple server such as
 * "python3 -m http.server" answers each range request with the whole file. Then aria2 stops each of
 * its connections with exit 8, and it cannot continue a partial file either.
 *
 * <p>This path keeps the main download as it is: it only adds flags at the end of the aria2 command
 * (the last value of an aria2 option is the one that applies), so aria2 uses one connection and no
 * range. A partial file cannot continue on such a server, so it is removed and the download starts
 * at zero. Every hash check stays the same.
 */
public final class NoRangeFallback {

    static final String[] FLAGS = {"--split=1", "--max-connection-per-server=1"};

    private static final int TIMEOUT_MS = 5000;

    private NoRangeFallback() {}

    /**
     * True when the server sends the whole file for a request of one byte. A network failure or any
     * other answer gives false: then the main download runs and reports the problem.
     */
    public static boolean needed(String fileUrl) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(fileUrl).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("Range", "bytes=0-0");
            return wholeFileAnswer(conn.getResponseCode());
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 200 to a range request = the server ignores ranges. 206 = it sends ranges. */
    static boolean wholeFileAnswer(int httpStatus) {
        return httpStatus == HttpURLConnection.HTTP_OK;
    }

    /**
     * Removes the partial file and its aria2 control file, then adds the flags at the end of
     * {@code command}. Call it before the source goes into the command.
     */
    public static void apply(List<String> command, File downloadDir, String fileName) {
        new File(downloadDir, fileName).delete();
        new File(downloadDir, fileName + ".aria2").delete();
        command.addAll(Arrays.asList(FLAGS));
    }
}
