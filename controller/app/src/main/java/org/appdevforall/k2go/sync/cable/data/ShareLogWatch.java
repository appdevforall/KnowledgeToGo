/*
 * ============================================================================
 * Name        : ShareLogWatch.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Follows the share daemon log (RsyncManager.DAEMON_LOG) so the
 *               sending phone sees a receiver on Wi-Fi (K2GO-584). Reads only;
 *               RsyncManager creates and deletes the file. K2GO-481: also
 *               reads the status that the receiver pushed (RsyncManager.statusFile).
 *               Lifecycle: start() starts one reader thread, stop() ends it;
 *               the Clone screen owns both.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.cable.data;

import android.content.Context;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import org.appdevforall.k2go.RsyncManager;
import org.appdevforall.k2go.sync.cable.domain.ShareSessions;
import org.appdevforall.k2go.sync.cable.domain.ShareSessions.WifiPeer;
import org.appdevforall.k2go.sync.domain.CloneStatus;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

public final class ShareLogWatch {

    private static final long POLL_MS = 1_000;

    private final File file;
    private final File statusFile;
    private final Supplier<String> shareCopyId;
    private final MutableLiveData<WifiPeer> peer = new MutableLiveData<>(WifiPeer.NONE);
    private final MutableLiveData<Boolean> cableStopped = new MutableLiveData<>(false);
    // K2GO-481 (D3): {Wi-Fi bytes sent, Wi-Fi average bytes/s or -1, cable bytes sent}
    private final MutableLiveData<long[]> sent = new MutableLiveData<>(new long[]{0, -1, 0});
    private Thread reader;

    /** {@code shareCopyId}: the copy ID of the share that runs now (null: none). */
    public ShareLogWatch(Context ctx, Supplier<String> shareCopyId) {
        file = new File(ctx.getApplicationContext().getCacheDir(), RsyncManager.DAEMON_LOG);
        statusFile = RsyncManager.statusFile(ctx.getApplicationContext());
        this.shareCopyId = shareCopyId;
    }

    public LiveData<WifiPeer> peer() {
        return peer;
    }

    /** K2GO-481: the copy stopped on the cable, see {@link ShareSessions#cableStopped}. */
    public LiveData<Boolean> cableStopped() {
        return cableStopped;
    }

    /** K2GO-481 (D3): {Wi-Fi bytes sent, Wi-Fi average bytes/s or -1, cable bytes sent}. */
    public LiveData<long[]> sent() {
        return sent;
    }

    public void start() {
        if (reader != null) return;
        reader = new Thread(this::follow, "share-log");
        reader.setDaemon(true);
        reader.start();
    }

    public void stop() {
        Thread r = reader;
        reader = null;
        if (r != null) r.interrupt();
    }

    private void follow() {
        ShareSessions sessions = new ShareSessions();
        long offset = 0;
        StringBuilder partial = new StringBuilder();
        WifiPeer last = null;
        Boolean lastCable = null;
        long[] lastSent = null;
        long statusTime = 0;
        while (!Thread.currentThread().isInterrupted()) {
            long now = System.currentTimeMillis();
            long size = file.length();   // 0 when the file does not exist
            if (size < offset) {         // a new share started a new log
                sessions = new ShareSessions();
                offset = 0;
                partial.setLength(0);
                statusTime = 0;
            }
            // Before the log lines: a session that starts after the status is a new copy.
            long t = statusFile.lastModified();   // 0 when there is no status; each push writes a new file
            if (t != statusTime) {
                statusTime = t;
                if (t != 0) sessions.status(readStatus(), shareCopyId.get());
            }
            if (size > offset) {
                try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
                    f.seek(offset);
                    byte[] b = new byte[(int) Math.min(size - offset, 64 * 1024)];
                    f.readFully(b);
                    offset += b.length;
                    partial.append(new String(b, StandardCharsets.UTF_8));
                    for (int nl; (nl = partial.indexOf("\n")) >= 0; ) {
                        sessions.feed(partial.substring(0, nl), now);
                        partial.delete(0, nl + 1);
                    }
                } catch (IOException ignored) {
                    // deleted between the size check and the read: the next poll resets
                }
            }
            boolean noLog = size == 0 && offset == 0;
            WifiPeer p = noLog ? WifiPeer.NONE : sessions.state(now);
            if (p != last) {
                last = p;
                peer.postValue(p);
            }
            boolean c = !noLog && sessions.cableStopped(now);
            if (lastCable == null || c != lastCable) {
                lastCable = c;
                cableStopped.postValue(c);
            }
            long[] s = {sessions.sentBytes(true), sessions.sendRate(true), sessions.sentBytes(false)};
            if (!java.util.Arrays.equals(s, lastSent)) {
                lastSent = s;
                sent.postValue(s);
            }
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** The other phone wrote this file: read a few bytes only, and parse() checks the exact form. */
    private CloneStatus readStatus() {
        try (RandomAccessFile f = new RandomAccessFile(statusFile, "r")) {
            byte[] b = new byte[(int) Math.min(f.length(), CloneStatus.MAX_BYTES + 1L)];
            f.readFully(b);
            return CloneStatus.parse(new String(b, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }
}
