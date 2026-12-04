/*
 * ============================================================================
 * Name        : ShareSessions.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : What the sharing phone knows about a receiver on Wi-Fi
 *               (K2GO-584), read from its own rsync daemon log. A session
 *               from 127.0.0.1 is the cable relay; any other address is
 *               Wi-Fi. K2GO-481: when the last session failed and none is
 *               open, the copy stopped on the path of that session. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.cable.domain;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ShareSessions {

    public enum WifiPeer {
        /** No receiver reached this phone over Wi-Fi. */
        NONE,
        /** A receiver reached this phone over Wi-Fi (it is checking or copying). */
        CONNECTED,
        /** A copy over Wi-Fi ended normally and no Wi-Fi session is open. */
        ENDED,
        /** K2GO-481: the last session failed or was cancelled on Wi-Fi, and no session is open. */
        STOPPED
    }

    /** Copies run as several sessions in a row: a short gap between them is not the end. */
    public static final long SETTLE_MS = 5_000;

    // "2026/11/19 12:26:14 [8754] <message>"
    private static final Pattern LINE = Pattern.compile("\\[(\\d+)] (.*)$");
    // "rsync on iiab_sync/ from iiab_peer@UNDETERMINED (192.168.1.151)"
    private static final Pattern START = Pattern.compile("rsync on \\S+ from \\S* ?\\(([^)]+)\\)");

    private static final class Session {
        final boolean wifi;
        boolean sent;

        Session(boolean wifi) {
            this.wifi = wifi;
        }
    }

    private final Map<String, Session> open = new HashMap<>();
    private boolean wifiSeen;
    private boolean wifiCopied;
    private long lastWifiEnd;
    // The last session that ended, on any path: a later good end on the other path clears a failure.
    private boolean lastEndFailed;
    private boolean lastEndWifi;
    private long lastEnd;
    private String lastEndPid;              // the session that just logged its totals
    private boolean copiedBeforeLastEnd;    // wifiCopied before that session ended

    /** One log line; {@code now} is when it was read. */
    public void feed(String line, long now) {
        Matcher m = LINE.matcher(line);
        if (!m.find()) return;
        String pid = m.group(1);
        String msg = m.group(2);
        Matcher s = START.matcher(msg);
        if (s.find()) {
            boolean wifi = !isLoopback(s.group(1));
            open.put(pid, new Session(wifi));
            if (wifi) wifiSeen = true;
            return;
        }
        boolean error = msg.startsWith("rsync error") || msg.contains("connection unexpectedly closed");
        Session x = open.get(pid);
        if (x == null) {
            // A broken session logs its "sent N bytes" totals first and its error after them.
            if (error && pid.equals(lastEndPid)) {
                wifiCopied = copiedBeforeLastEnd;
                ended(true, lastEndWifi, now);
            }
            return;
        }
        if (msg.equals("send")) {   // "log format = %o": one line per sent file
            x.sent = true;
        } else if (msg.startsWith("sent ") && msg.contains(" bytes")) {   // normal end, unless an error follows
            open.remove(pid);
            copiedBeforeLastEnd = wifiCopied;
            if (x.wifi) {
                if (x.sent) wifiCopied = true;
                lastWifiEnd = now;
            }
            ended(false, x.wifi, now);
            lastEndPid = pid;
        } else if (error) {
            open.remove(pid);   // a failed or cancelled session is not a finished copy
            if (x.wifi) lastWifiEnd = now;
            ended(true, x.wifi, now);
        }
    }

    private void ended(boolean failed, boolean wifi, long now) {
        lastEndPid = null;
        lastEndFailed = failed;
        lastEndWifi = wifi;
        lastEnd = now;
    }

    public WifiPeer state(long now) {
        for (Session x : open.values()) {
            if (x.wifi) return WifiPeer.CONNECTED;
        }
        // A failed session is often followed at once by a retry: wait the settle time first. After a
        // failure on the cable, an earlier Wi-Fi copy is not "done": the Wi-Fi row shows the network.
        if (stopped(now)) return lastEndWifi ? WifiPeer.STOPPED : WifiPeer.NONE;
        if (wifiCopied && now - lastWifiEnd >= SETTLE_MS) return WifiPeer.ENDED;
        return wifiSeen ? WifiPeer.CONNECTED : WifiPeer.NONE;
    }

    /** K2GO-481: the copy stopped on the cable (the last session failed there) and no session is open. */
    public boolean cableStopped(long now) {
        return stopped(now) && !lastEndWifi;
    }

    private boolean stopped(long now) {
        return open.isEmpty() && lastEndFailed && now - lastEnd >= SETTLE_MS;
    }

    private static boolean isLoopback(String ip) {
        return ip.equals("127.0.0.1") || ip.equals("::1") || ip.equals("::ffff:127.0.0.1");
    }
}
