package org.appdevforall.k2go.sync.cable.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.appdevforall.k2go.sync.cable.domain.ShareSessions.WifiPeer;
import org.appdevforall.k2go.sync.domain.CloneStatus;
import org.junit.Test;

public class ShareSessionsTest {

    private static final String T = "2026/11/19 12:26:14 ";

    private static void session(ShareSessions s, String pid, String ip, boolean sends, long end) {
        s.feed(T + "[" + pid + "] connect from UNDETERMINED (" + ip + ")", end - 10);
        s.feed(T + "[" + pid + "] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (" + ip + ")", end - 10);
        s.feed(T + "[" + pid + "] building file list", end - 9);
        if (sends) s.feed(T + "[" + pid + "] send", end - 5);
        s.feed(T + "[" + pid + "] sent 3257581 bytes  received 20552 bytes  total size 6931191754", end);
    }

    @Test
    public void nothingInTheLogIsNone() {
        ShareSessions s = new ShareSessions();
        s.feed(T + "[8748] rsyncd version 3.5.2 starting, listening on port 8730", 0);
        assertEquals(WifiPeer.NONE, s.state(0));
    }

    @Test
    public void probeConnectionsAreNotASession() {
        ShareSessions s = new ShareSessions();
        s.feed(T + "[9001] connect from UNDETERMINED (192.168.1.151)", 0);
        assertEquals(WifiPeer.NONE, s.state(0));
    }

    @Test
    public void cableSessionsAreNotWifi() {
        ShareSessions s = new ShareSessions();
        session(s, "8754", "127.0.0.1", true, 1_000);
        assertEquals(WifiPeer.NONE, s.state(60_000));
    }

    @Test
    public void openWifiSessionIsConnected() {
        ShareSessions s = new ShareSessions();
        s.feed(T + "[8754] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (192.168.1.151)", 0);
        assertEquals(WifiPeer.CONNECTED, s.state(0));
    }

    @Test
    public void dryRunAloneStaysConnected() {
        ShareSessions s = new ShareSessions();
        session(s, "8754", "192.168.1.151", false, 1_000);
        assertEquals(WifiPeer.CONNECTED, s.state(60_000));
    }

    @Test
    public void finishedCopyEndsAfterTheSettleTime() {
        ShareSessions s = new ShareSessions();
        session(s, "8754", "192.168.1.151", false, 1_000);   // dry run
        session(s, "8760", "192.168.1.151", true, 20_000);   // copy
        assertEquals(WifiPeer.CONNECTED, s.state(20_000 + ShareSessions.SETTLE_MS - 1));
        assertEquals(WifiPeer.ENDED, s.state(20_000 + ShareSessions.SETTLE_MS));
    }

    private static void failed(ShareSessions s, String pid, long end) {
        failed(s, pid, "192.168.1.151", end);
    }

    private static void failed(ShareSessions s, String pid, String ip, long end) {
        s.feed(T + "[" + pid + "] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (" + ip + ")", end - 2);
        s.feed(T + "[" + pid + "] send", end - 1);
        s.feed(T + "[" + pid + "] rsync error: error in socket IO (code 10) at io.c(848) [sender=3.5.2]", end);
    }

    @Test
    public void failedSessionStopsAfterTheSettleTime() {
        ShareSessions s = new ShareSessions();
        failed(s, "8760", 2);
        assertEquals(WifiPeer.CONNECTED, s.state(2 + ShareSessions.SETTLE_MS - 1));   // a retry may come
        assertEquals(WifiPeer.STOPPED, s.state(2 + ShareSessions.SETTLE_MS));
    }

    @Test
    public void failureAfterSomeCopiedFilesIsStoppedNotEnded() {
        ShareSessions s = new ShareSessions();
        session(s, "8760", "192.168.1.151", true, 1_000);
        failed(s, "8770", 2_000);
        assertEquals(WifiPeer.STOPPED, s.state(60_000));
    }

    @Test
    public void retryThatFinishesEndsTheCopy() {
        ShareSessions s = new ShareSessions();
        failed(s, "8760", 1_000);
        session(s, "8770", "192.168.1.151", true, 3_000);
        assertEquals(WifiPeer.ENDED, s.state(60_000));
    }

    @Test
    public void retryAfterAFailureIsConnectedAgain() {
        ShareSessions s = new ShareSessions();
        failed(s, "8760", 1_000);
        s.feed(T + "[8770] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (192.168.1.151)", 60_000);
        assertEquals(WifiPeer.CONNECTED, s.state(60_000));
    }

    @Test
    public void newSessionAfterTheEndIsConnectedAgain() {
        ShareSessions s = new ShareSessions();
        session(s, "8760", "192.168.1.151", true, 1_000);
        s.feed(T + "[8800] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (192.168.1.152)", 60_000);
        assertEquals(WifiPeer.CONNECTED, s.state(60_000));
    }

    // K2GO-481: the cable (sessions from 127.0.0.1)

    @Test
    public void cableFailureAloneStopsTheCableNotWifi() {
        ShareSessions s = new ShareSessions();
        failed(s, "8760", "127.0.0.1", 1_000);
        assertEquals(false, s.cableStopped(1_000 + ShareSessions.SETTLE_MS - 1));
        assertEquals(true, s.cableStopped(1_000 + ShareSessions.SETTLE_MS));
        assertEquals(WifiPeer.NONE, s.state(60_000));
    }

    @Test
    public void cableFailureAfterAnEarlierWifiCopyIsNotDone() {
        ShareSessions s = new ShareSessions();
        session(s, "8754", "192.168.1.151", true, 1_000);   // an earlier copy over Wi-Fi
        failed(s, "8760", "127.0.0.1", 20_000);
        assertEquals(true, s.cableStopped(60_000));
        assertEquals(WifiPeer.NONE, s.state(60_000));
    }

    @Test
    public void pulledCableWhileWifiCarriesIsNotAStop() {
        ShareSessions s = new ShareSessions();
        s.feed(T + "[8770] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (192.168.1.151)", 900);
        failed(s, "8760", "127.0.0.1", 1_000);
        assertEquals(false, s.cableStopped(60_000));   // the Wi-Fi session is still open
        s.feed(T + "[8770] send", 30_000);
        s.feed(T + "[8770] sent 3257581 bytes  received 20552 bytes  total size 6931191754", 40_000);
        assertEquals(false, s.cableStopped(60_000));   // the copy continued on Wi-Fi
        assertEquals(WifiPeer.ENDED, s.state(60_000));
    }

    @Test
    public void wifiFailureThatTheCableFinishesIsNotAStop() {
        ShareSessions s = new ShareSessions();
        failed(s, "8760", 1_000);
        session(s, "8770", "127.0.0.1", true, 20_000);
        assertEquals(false, s.cableStopped(60_000));
        assertEquals(WifiPeer.CONNECTED, s.state(60_000));   // the Wi-Fi peer was seen, it is not stopped
    }

    /** The real order of a broken session (device log, 2026-12-03): totals first, then the error. */
    private static void brokenAfterTotals(ShareSessions s, String pid, String ip, long end) {
        s.feed(T + "[" + pid + "] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (" + ip + ")", end - 2);
        s.feed(T + "[" + pid + "] send", end - 1);
        s.feed(T + "[" + pid + "] rsync: [sender] write error: Broken pipe (32)", end);
        s.feed(T + "[" + pid + "] sent 58275900 bytes  received 81 bytes  total size 157286400", end);
        s.feed(T + "[" + pid + "] rsync error: error in socket IO (code 10) at io.c(967) [sender=3.5.2]", end);
    }

    @Test
    public void errorAfterTheTotalsIsAFailureNotACopy() {
        ShareSessions s = new ShareSessions();
        session(s, "3132", "192.168.1.167", false, 1_000);   // dry run
        brokenAfterTotals(s, "3147", "192.168.1.167", 20_000);
        assertEquals(WifiPeer.STOPPED, s.state(20_000 + ShareSessions.SETTLE_MS));
    }

    @Test
    public void errorAfterTheTotalsOnTheCableStopsTheCable() {
        ShareSessions s = new ShareSessions();
        session(s, "3100", "192.168.1.167", true, 1_000);   // an earlier good copy over Wi-Fi
        brokenAfterTotals(s, "3147", "127.0.0.1", 20_000);
        assertEquals(true, s.cableStopped(60_000));
        assertEquals(WifiPeer.NONE, s.state(60_000));
    }

    @Test
    public void anErrorOfAnOlderSessionDoesNotUndoALaterGoodEnd() {
        ShareSessions s = new ShareSessions();
        session(s, "3100", "192.168.1.167", true, 1_000);
        session(s, "3200", "192.168.1.167", true, 2_000);
        s.feed(T + "[3100] rsync error: error in socket IO (code 10) at io.c(967) [sender=3.5.2]", 3_000);
        assertEquals(WifiPeer.ENDED, s.state(60_000));
    }

    // K2GO-481 (D1): the receiver's status says how the copy ended, with no settle time.
    @Test
    public void aDoneStatusEndsTheCopyAtOnce() {
        ShareSessions s = new ShareSessions();
        session(s, "8760", "192.168.1.151", true, 20_000);
        s.status(CloneStatus.done("K7MF"), "K7MF");
        assertEquals(WifiPeer.ENDED, s.state(20_001));
    }

    @Test
    public void aDoneStatusWinsOverAFailedSession() {
        ShareSessions s = new ShareSessions();
        s.feed(T + "[8760] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (192.168.1.151)", 0);
        s.feed(T + "[8760] rsync error: timeout in data send/receive (code 30)", 1_000);
        s.status(CloneStatus.done("K7MF"), "K7MF");
        assertEquals(WifiPeer.ENDED, s.state(60_000));
        assertFalse(s.cableStopped(60_000));
    }

    @Test
    public void aDoneStatusAfterACableCopyIsNotDoneOnWifi() {
        ShareSessions s = new ShareSessions();
        session(s, "8754", "192.168.1.151", false, 1_000);   // dry run on Wi-Fi
        session(s, "8760", "127.0.0.1", true, 20_000);       // the copy on the cable
        s.status(CloneStatus.done("K7MF"), "K7MF");
        assertEquals(WifiPeer.NONE, s.state(20_001));
    }

    @Test
    public void aStoppedStatusOnTheCableIsCableStoppedAtOnce() {
        ShareSessions s = new ShareSessions();
        session(s, "8760", "127.0.0.1", true, 20_000);
        s.status(CloneStatus.stopped("K7MF", 40, 12), "K7MF");
        assertTrue(s.cableStopped(20_001));
        assertEquals(WifiPeer.NONE, s.state(20_001));
    }

    @Test
    public void aStatusOfAnotherShareIsIgnored() {
        ShareSessions s = new ShareSessions();
        session(s, "8760", "192.168.1.151", true, 20_000);
        s.status(CloneStatus.done("K7MF"), "ABCD");
        assertEquals(WifiPeer.CONNECTED, s.state(20_001));   // the log fallback: still in the settle time
        s.status(CloneStatus.done("K7MF"), null);
        assertEquals(WifiPeer.CONNECTED, s.state(20_001));
    }

    @Test
    public void aNewSessionClearsTheStatus() {
        ShareSessions s = new ShareSessions();
        session(s, "8760", "192.168.1.151", true, 20_000);
        s.status(CloneStatus.stopped("K7MF", 40, 30), "K7MF");
        assertEquals(WifiPeer.STOPPED, s.state(20_001));
        s.feed(T + "[8770] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (192.168.1.151)", 21_000);   // Retry
        assertEquals(WifiPeer.CONNECTED, s.state(21_000));
        s.feed(T + "[8770] sent 10 bytes  received 20 bytes  total size 30", 22_000);
        assertEquals(WifiPeer.ENDED, s.state(22_000 + ShareSessions.SETTLE_MS));   // the old status does not come back
    }

    @Test
    public void theStatusPushIsNotACopySession() {
        ShareSessions s = new ShareSessions();
        s.feed(T + "[8790] rsync to k2go_status/ from iiab_peer@UNDETERMINED (192.168.1.151)", 0);
        s.feed(T + "[8790] recv 34", 0);
        s.feed(T + "[8790] sent 50 bytes  received 120 bytes  total size 34", 100);
        assertEquals(WifiPeer.NONE, s.state(60_000));
    }

    @Test
    public void sendWithBytesCountsAsSent() {
        ShareSessions s = new ShareSessions();
        s.feed(T + "[8760] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (192.168.1.151)", 0);
        s.feed(T + "[8760] send 4096", 1);
        s.feed(T + "[8760] sent 5000 bytes  received 20 bytes  total size 4096", 2);
        assertEquals(WifiPeer.ENDED, s.state(2 + ShareSessions.SETTLE_MS));
    }

    // K2GO-481 (D3): the bytes sent per path, from "send <bytes>" lines.
    @Test
    public void bytesAndSpeedPerPath() {
        ShareSessions s = new ShareSessions();
        s.feed("2026/12/04 10:00:00 [8760] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (192.168.1.151)", 0);
        s.feed("2026/12/04 10:00:00 [8761] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (127.0.0.1)", 0);
        s.feed("2026/12/04 10:00:05 [8760] send 50000000", 0);
        s.feed("2026/12/04 10:00:10 [8760] send 50000000", 0);
        s.feed("2026/12/04 10:00:10 [8761] send 7", 0);
        s.feed("2026/12/04 10:00:10 [8761] send", 0);   // the old log format has no bytes
        assertEquals(100_000_000, s.sentBytes(true));
        assertEquals(10_000_000, s.sendRate(true));
        assertEquals(7, s.sentBytes(false));
    }

    @Test
    public void aDoneStatusStartsANewCount() {
        ShareSessions s = new ShareSessions();
        s.feed("2026/12/04 10:00:00 [8760] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (192.168.1.151)", 0);
        s.feed("2026/12/04 10:00:09 [8760] send 900", 0);
        s.status(CloneStatus.stopped("K7MF", 10, 30), "K7MF");
        assertEquals(900, s.sentBytes(true));   // a retry continues the count
        s.status(CloneStatus.done("K7MF"), "K7MF");
        assertEquals(900, s.sentBytes(true));   // still this copy until a new session starts
        s.feed("2026/12/04 10:05:00 [8770] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (127.0.0.1)", 0);
        assertEquals(0, s.sentBytes(true));
        assertEquals(-1, s.sendRate(true));
    }

    // Found on the phones: a cable-only copy after a Wi-Fi copy of the same share said "done on Wi-Fi".
    @Test
    public void aCableCopyAfterAWifiCopyIsNotDoneOnWifi() {
        ShareSessions s = new ShareSessions();
        // First copy: data on Wi-Fi, and its last session ends on the cable.
        s.feed(T + "[8760] rsync on iiab_sync/ from iiab_peer@UNDETERMINED (192.168.1.151)", 10_000);
        s.feed(T + "[8760] send 500", 11_000);
        s.feed(T + "[8760] sent 600 bytes  received 20 bytes  total size 500", 12_000);
        session(s, "8765", "127.0.0.1", false, 20_000);
        s.status(CloneStatus.done("K7MF"), "K7MF");
        assertEquals(WifiPeer.ENDED, s.state(20_001));
        session(s, "8770", "127.0.0.1", true, 40_000);       // second copy, cable only
        s.status(CloneStatus.done("K7MF"), "K7MF");
        assertEquals(WifiPeer.NONE, s.state(40_001));
    }
}
