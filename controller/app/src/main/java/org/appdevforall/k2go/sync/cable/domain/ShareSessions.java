/*
 * ============================================================================
 * Name        : ShareSessions.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : What the sharing phone knows about a receiver on Wi-Fi
 *               (K2GO-584), read from its own rsync daemon log. A session
 *               from 127.0.0.1 is the cable relay; any other address is
 *               Wi-Fi. K2GO-481: when the last session failed and none is
 *               open, the copy stopped on the path of that session. When the
 *               receiver pushed its status (decision D1), that status says how
 *               the copy ended; the log rules stay as the fallback for an older
 *               receiver. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.cable.domain;

import org.appdevforall.k2go.sync.domain.CloneStatus;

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
    // "rsync on iiab_sync/ from iiab_peer@UNDETERMINED (192.168.1.151)". A status push logs
    // "rsync to k2go_status/ ...": it is not a copy session.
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
    // K2GO-481: how the receiver says its copy ended. Null: no status since the last session start.
    private CloneStatus status;
    // K2GO-481 (D3): what this phone sent on each path in the current copy.
    private final SendMeter wifiSent = new SendMeter();
    private final SendMeter cableSent = new SendMeter();

    /**
     * K2GO-481 (D1): the receiver pushed a status. Only a status of this share counts. Give it
     * before the log lines read in the same poll: a session that starts after it is a new copy.
     */
    public void status(CloneStatus s, String shareCopyId) {
        if (s == null || !s.copyId.equals(shareCopyId)) return;
        status = s;
    }

    /** K2GO-481 (D3): the bytes this phone sent on the path in the current copy. */
    public long sentBytes(boolean wifi) {
        return (wifi ? wifiSent : cableSent).bytes();
    }

    /** K2GO-481 (D3): the average speed on the path in the current copy, or -1 (see SendMeter). */
    public long sendRate(boolean wifi) {
        return (wifi ? wifiSent : cableSent).rate();
    }

    /** One log line; {@code now} is when it was read. */
    public void feed(String line, long now) {
        Matcher m = LINE.matcher(line);
        if (!m.find()) return;
        String pid = m.group(1);
        String msg = m.group(2);
        long sec = SendMeter.logSeconds(line);
        Matcher s = START.matcher(msg);
        if (s.find()) {
            boolean wifi = !isLoopback(s.group(1));
            if (status != null && status.state == CloneStatus.State.DONE) {   // a new copy starts
                wifiSent.reset();
                cableSent.reset();
            }
            open.put(pid, new Session(wifi));
            (wifi ? wifiSent : cableSent).sessionStart(sec);
            if (wifi) wifiSeen = true;
            status = null;   // a new copy (or a retry): the old status is about the copy before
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
        // One line per sent file: "send" (log format %o), "send <bytes>" since K2GO-481 (%o %b).
        if (msg.equals("send") || msg.startsWith("send ")) {
            x.sent = true;
            (x.wifi ? wifiSent : cableSent).sent(sentBytes(msg), sec);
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
        if (status != null && open.isEmpty()) {
            // The receiver said it: no settle time. Done on Wi-Fi only when Wi-Fi carried this copy.
            if (status.state == CloneStatus.State.DONE) {
                // wifiSent counts this copy only; wifiCopied counts the whole share.
                return wifiSent.bytes() > 0 || lastEndWifi ? WifiPeer.ENDED : WifiPeer.NONE;
            }
            return lastEndWifi ? WifiPeer.STOPPED : WifiPeer.NONE;
        }
        // A failed session is often followed at once by a retry: wait the settle time first. After a
        // failure on the cable, an earlier Wi-Fi copy is not "done": the Wi-Fi row shows the network.
        if (stopped(now)) return lastEndWifi ? WifiPeer.STOPPED : WifiPeer.NONE;
        if (wifiCopied && now - lastWifiEnd >= SETTLE_MS) return WifiPeer.ENDED;
        return wifiSeen ? WifiPeer.CONNECTED : WifiPeer.NONE;
    }

    /** K2GO-481: the copy stopped on the cable (the last session failed there) and no session is open. */
    public boolean cableStopped(long now) {
        if (status != null && open.isEmpty()) return status.state == CloneStatus.State.STOPPED && !lastEndWifi;
        return stopped(now) && !lastEndWifi;
    }

    private boolean stopped(long now) {
        return open.isEmpty() && lastEndFailed && now - lastEnd >= SETTLE_MS;
    }

    private static long sentBytes(String sendLine) {
        try {
            return sendLine.length() > 5 ? Long.parseLong(sendLine.substring(5).trim()) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static boolean isLoopback(String ip) {
        return ip.equals("127.0.0.1") || ip.equals("::1") || ip.equals("::ffff:127.0.0.1");
    }
}
