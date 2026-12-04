package org.appdevforall.k2go.sync.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/**
 * Unit tests for {@link RsyncConfig} — the rsyncd.conf / URL / argv builders for
 * the Share transport (S14 step 1). Pure JVM, no Android dependencies.
 */
public class RsyncConfigTest {

    @Test
    public void daemonConfContainsAllDirectives() {
        String conf = RsyncConfig.buildDaemonConf(
                "/c/rsyncd.pid", "/c/rsyncd.lock", 8730,
                "iiab_sync", "/data/share", "iiab_peer", "/c/rsyncd.secrets");

        assertTrue(conf.startsWith("pid file = /c/rsyncd.pid\n"));
        assertTrue(conf.contains("lock file = /c/rsyncd.lock\n"));
        assertTrue(conf.contains("port = 8730\n"));
        assertTrue(conf.contains("use chroot = no\n"));
        assertTrue(conf.contains("[iiab_sync]\n"));
        assertTrue(conf.contains("path = /data/share\n"));
        assertTrue(conf.contains("read only = yes\n"));
        assertTrue(conf.contains("max connections = 3\n"));
        assertTrue(conf.contains("auth users = iiab_peer\n"));
        assertTrue(conf.contains("secrets file = /c/rsyncd.secrets\n"));
        assertFalse(conf.contains("exclude from"));
    }

    @Test
    public void daemonConfCarriesTheExcludeFile() {
        String conf = RsyncConfig.buildDaemonConf("/c/rsyncd.pid", "/c/rsyncd.lock", 8730,
                "iiab_sync", "/data/share", "iiab_peer", "/c/rsyncd.secrets", "/c/ex.rsync");
        assertTrue(conf.endsWith("exclude from = /c/ex.rsync\n"));
        assertTrue(conf.indexOf("exclude from") > conf.indexOf("[iiab_sync]"));
    }

    @Test
    public void daemonLogHasNoFileNames() {
        String conf = RsyncConfig.buildDaemonConf("/c/rsyncd.pid", "/c/rsyncd.lock", 8730,
                "iiab_sync", "/data/share", "iiab_peer", "/c/rsyncd.secrets", null, "/c/rsyncd.log");
        assertTrue(conf.contains("log file = /c/rsyncd.log\n"));
        assertTrue(conf.contains("log format = %o %b\n"));
        assertFalse(conf.contains(CloneStatus.MODULE));
        String none = RsyncConfig.buildDaemonConf("/c/rsyncd.pid", "/c/rsyncd.lock", 8730,
                "iiab_sync", "/data/share", "iiab_peer", "/c/rsyncd.secrets");
        assertTrue(none.contains("log file = /dev/null\n"));
        assertFalse(none.contains("transfer logging"));
    }

    // K2GO-481: the status module takes one file, is write only, and has its own lock.
    @Test
    public void statusModuleIsWriteOnlyWithItsOwnLock() {
        String conf = RsyncConfig.buildDaemonConf("/c/rsyncd.pid", "/c/rsyncd.lock", 8730,
                "iiab_sync", "/data/share", "iiab_peer", "/c/rsyncd.secrets", null, "/c/rsyncd.log",
                "/c/clone-status", "/c/rsyncd-status.lock");
        int at = conf.indexOf("[" + CloneStatus.MODULE + "]");
        assertTrue(conf.indexOf("[iiab_sync]") < at);
        String status = conf.substring(at);
        assertTrue(status.contains("path = /c/clone-status\n"));
        assertTrue(status.contains("write only = yes\n"));
        assertTrue(status.contains("read only = no\n"));
        assertTrue(status.contains("lock file = /c/rsyncd-status.lock\n"));
        assertTrue(status.contains("auth users = iiab_peer\n"));
        assertTrue(status.indexOf("include = /status\n") < status.indexOf("exclude = *\n"));
    }

    @Test
    public void statusPushHasAShortTimeout() {
        List<String> a = RsyncConfig.statusPushArgs("/b/rsync", "/s/p", "/c/status",
                "rsync://u@10.0.0.1:8730/k2go_status/");
        assertEquals("--timeout=" + RsyncConfig.STATUS_TIMEOUT_S, a.get(1));
        assertEquals("rsync://u@10.0.0.1:8730/k2go_status/", a.get(a.size() - 1));
    }

    @Test
    public void remoteUrlIsWellFormed() {
        assertEquals("rsync://iiab_peer@192.168.1.50:8730/iiab_sync/",
                RsyncConfig.buildRemoteUrl("iiab_peer", "192.168.1.50", 8730, "iiab_sync"));
    }

    @Test
    public void serverArgsAreExact() {
        List<String> a = RsyncConfig.serverArgs("/lib/librsync.so", "/c/rsyncd.conf");
        assertEquals("/lib/librsync.so", a.get(0));
        assertEquals("--daemon", a.get(1));
        assertEquals("--no-detach", a.get(2));
        assertEquals("--config=/c/rsyncd.conf", a.get(3));
        assertEquals(4, a.size());
    }

    @Test
    public void clientArgsAreExact() {
        List<String> a = RsyncConfig.clientArgs(
                "/lib/librsync.so", "/c/rsync_client.pass",
                "rsync://iiab_peer@h:8730/iiab_sync/", "/dest");
        assertEquals("/lib/librsync.so", a.get(0));
        assertEquals("-av", a.get(1));
        assertEquals("--delete", a.get(2));
        assertEquals("--info=progress2", a.get(3));
        assertEquals("--partial", a.get(4));
        assertEquals("--password-file=/c/rsync_client.pass", a.get(5));
        assertEquals("--timeout=60", a.get(6));
        assertEquals("rsync://iiab_peer@h:8730/iiab_sync/", a.get(7));
        assertEquals("/dest", a.get(8));
        assertEquals(9, a.size());
    }

    @Test
    public void dryRunArgsCarryDryRunAndStats() {
        List<String> a = RsyncConfig.dryRunArgs(
                "/lib/librsync.so", "/c/rsync_client.pass",
                "rsync://iiab_peer@h:8730/iiab_sync/", "/dest");
        assertTrue(a.contains("--dry-run"));
        assertTrue(a.contains("--stats"));
        assertEquals("--password-file=/c/rsync_client.pass", a.get(5));
        assertTrue(a.contains("--timeout=60"));
        assertEquals(9, a.size());
    }

    @Test
    public void withExcludesGoesBeforeTheSource() {
        List<String> a = RsyncConfig.withExcludes(RsyncConfig.clientArgs(
                "/lib/librsync.so", "/c/p", "rsync://u@h:1/m/", "/dest"), "/c/ex.rsync",
                java.util.Collections.singletonList("P /sdcard/"));
        // The protect rule comes before the excludes: rsync uses the first rule that matches.
        assertEquals("--filter=P /sdcard/", a.get(7));
        assertEquals("--exclude-from=/c/ex.rsync", a.get(8));
        assertEquals("--delete-excluded", a.get(9));
        assertEquals("rsync://u@h:1/m/", a.get(10));
        assertEquals("/dest", a.get(11));
    }

    @Test
    public void listArgsAddTheOutFormatBeforeTheSource() {
        List<String> a = RsyncConfig.listArgs("/lib/librsync.so", "/c/p", "rsync://u@h:1/m/", "/dest", "K2F %l %n");
        assertTrue(a.contains("--dry-run"));
        assertEquals("--out-format=K2F %l %n", a.get(a.size() - 3));
        assertEquals("rsync://u@h:1/m/", a.get(a.size() - 2));
    }

    @Test
    public void chunkArgsCopyOnlyTheListAndNeverDelete() {
        List<String> a = RsyncConfig.chunkArgs("/lib/librsync.so", "/c/p", "rsync://u@127.0.0.1:40001/m/", "/dest", "/c/chunk-3.txt");
        assertTrue(a.contains("--files-from=/c/chunk-3.txt"));
        assertTrue(a.contains("--timeout=60"));
        assertTrue(a.contains("--partial"));
        assertFalse(a.contains("--delete"));
        assertEquals("/dest", a.get(a.size() - 1));
    }
}
