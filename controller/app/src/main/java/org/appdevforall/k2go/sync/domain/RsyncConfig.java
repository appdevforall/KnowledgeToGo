/*
 * ============================================================================
 * Name        : RsyncConfig.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Domain builders for the rsync transport's configuration: the
 *               rsyncd.conf daemon file, the rsync:// client URL, and the argv
 *               for the server / client / dry-run invocations. Pure (no
 *               android.*, no I/O, no process launch), so it is unit-testable on
 *               a plain JVM and clonable by an external host (Share-export, S14
 *               step 1). The binary path and credentials are passed in by the
 *               caller; this class only assembles strings/argv. Behaviour is
 *               unchanged from the previous inline construction in RsyncManager.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.domain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class RsyncConfig {

    /**
     * K2GO-481: the client --timeout in seconds. The daemon uses the lower of this and its own
     * {@code timeout = 300}, so a silent receiver ends on the sender in about this time. A draft
     * value (decision D4).
     */
    public static final int CLIENT_TIMEOUT_S = 60;
    /** K2GO-481: the status push, and the status module of the daemon. */
    public static final int STATUS_TIMEOUT_S = 15;

    private RsyncConfig() {
    }

    /**
     * Builds the rsyncd.conf served by {@code rsync --daemon}. Callers must have
     * validated {@code user}/{@code sharePath} (see {@link SyncCredentialValidator})
     * before passing them, since they are interpolated verbatim.
     */
    public static String buildDaemonConf(String pidPath, String lockPath, int port,
                                         String moduleName, String sharePath,
                                         String user, String secretsPath) {
        return buildDaemonConf(pidPath, lockPath, port, moduleName, sharePath, user, secretsPath, null);
    }

    /**
     * Same, plus a daemon-side exclude file (may be null). The daemon enforces it, so the
     * receiver never gets those files, whatever its own options are.
     */
    public static String buildDaemonConf(String pidPath, String lockPath, int port,
                                         String moduleName, String sharePath,
                                         String user, String secretsPath, String excludeFromPath) {
        return buildDaemonConf(pidPath, lockPath, port, moduleName, sharePath, user, secretsPath,
                excludeFromPath, null);
    }

    /**
     * Same, plus the daemon log (may be null: no log). K2GO-584: the log is how the sharing phone
     * learns that a receiver connected and finished, also over Wi-Fi.
     */
    public static String buildDaemonConf(String pidPath, String lockPath, int port,
                                         String moduleName, String sharePath,
                                         String user, String secretsPath, String excludeFromPath,
                                         String logPath) {
        return buildDaemonConf(pidPath, lockPath, port, moduleName, sharePath, user, secretsPath,
                excludeFromPath, logPath, null, null);
    }

    /**
     * Same, plus the status module (K2GO-481, decision D1): the receiver pushes one status line
     * there when its copy ends. Write only, so nobody reads the sender's files through it; its own
     * lock file, so it does not take the slots of the share. Null paths: no status module.
     */
    public static String buildDaemonConf(String pidPath, String lockPath, int port,
                                         String moduleName, String sharePath,
                                         String user, String secretsPath, String excludeFromPath,
                                         String logPath, String statusPath, String statusLockPath) {
        return "pid file = " + pidPath + "\n" +
                "lock file = " + lockPath + "\n" +
                "port = " + port + "\n" +
                "use chroot = no\n" +
                "log file = " + (logPath != null ? logPath : "/dev/null") + "\n" +
                // One "send <bytes>" per sent file: no file names, no addresses. A dry run logs none.
                (logPath != null ? "transfer logging = yes\nlog format = %o %b\n" : "") +
                "reverse lookup = no\n" +
                "\n" +
                "[" + moduleName + "]\n" +
                "path = " + sharePath + "\n" +
                "comment = IIAB Peer-to-Peer Sync\n" +
                "read only = yes\n" +
                "timeout = 300\n" +
                "max connections = 3\n" +
                "auth users = " + user + "\n" +
                "secrets file = " + secretsPath + "\n" +
                (excludeFromPath != null ? "exclude from = " + excludeFromPath + "\n" : "") +
                (statusPath != null && statusLockPath != null ? "\n" +
                        "[" + CloneStatus.MODULE + "]\n" +
                        "path = " + statusPath + "\n" +
                        "read only = no\n" +
                        "write only = yes\n" +
                        "lock file = " + statusLockPath + "\n" +
                        "max connections = 1\n" +
                        "timeout = " + STATUS_TIMEOUT_S + "\n" +
                        "auth users = " + user + "\n" +
                        "secrets file = " + secretsPath + "\n" +
                        "include = /" + CloneStatus.FILE + "\n" +
                        "exclude = *\n" : "");
    }

    /**
     * K2GO-481: push the status file to the sender's status module. A short timeout: the copy is
     * over, and a push that cannot go through is not retried (the sender sees the lost link).
     */
    public static List<String> statusPushArgs(String rsyncBinPath, String passFilePath,
                                              String localStatusFile, String statusUrl) {
        return new ArrayList<>(Arrays.asList(
                rsyncBinPath,
                "--timeout=" + STATUS_TIMEOUT_S,
                "--contimeout=" + STATUS_TIMEOUT_S,
                "--password-file=" + passFilePath,
                localStatusFile,
                statusUrl));
    }

    /** Builds the {@code rsync://user@host:port/module/} client URL. */
    public static String buildRemoteUrl(String user, String hostIp, int port, String moduleName) {
        return "rsync://" + user + "@" + hostIp + ":" + port + "/" + moduleName + "/";
    }

    /** argv for the daemon (server) process. */
    public static List<String> serverArgs(String rsyncBinPath, String configPath) {
        return new ArrayList<>(Arrays.asList(
                rsyncBinPath,
                "--daemon",
                "--no-detach",
                "--config=" + configPath));
    }

    /** argv for the pull (client) transfer. */
    public static List<String> clientArgs(String rsyncBinPath, String passFilePath,
                                          String remoteUrl, String destDir) {
        return new ArrayList<>(Arrays.asList(
                rsyncBinPath,
                "-av",
                "--delete",
                "--info=progress2",
                "--partial",
                "--password-file=" + passFilePath,
                "--timeout=" + CLIENT_TIMEOUT_S,
                remoteUrl,
                destDir));
    }

    /**
     * Adds a client-side exclude file to a pull argv ({@link #clientArgs} or {@link #dryRunArgs}).
     * The client sends the rules to the sender, so a sender without its own list does not send
     * those files either. --delete-excluded also removes them from the destination, except what
     * a {@code protectRules} entry ("P /path/") keeps: those go first, as the first match wins.
     */
    public static List<String> withExcludes(List<String> pullArgs, String excludeFromPath,
                                            List<String> protectRules) {
        List<String> a = new ArrayList<>(pullArgs);
        int src = a.size() - 2;   // the remote URL, then the destination
        List<String> extra = new ArrayList<>();
        for (String rule : protectRules) extra.add("--filter=" + rule);
        extra.add("--exclude-from=" + excludeFromPath);
        extra.add("--delete-excluded");
        a.addAll(src, extra);
        return a;
    }

    /**
     * K2GO-576: a dry-run that also lists each file to copy (size and name) with
     * {@code outFormat}, so the transfer can be cut into chunks. Same filters as the pull.
     */
    public static List<String> listArgs(String rsyncBinPath, String passFilePath,
                                        String remoteUrl, String destDir, String outFormat) {
        List<String> a = dryRunArgs(rsyncBinPath, passFilePath, remoteUrl, destDir);
        a.add(a.size() - 2, "--out-format=" + outFormat);
        return a;
    }

    /**
     * K2GO-576: one chunk of a split pull: only the files listed in {@code filesFromPath}, no
     * --delete (it needs recursion; a last whole-tree pull deletes). The list came from a
     * filtered dry-run, so no exclude rules are needed here.
     */
    public static List<String> chunkArgs(String rsyncBinPath, String passFilePath,
                                         String remoteUrl, String destDir, String filesFromPath) {
        return new ArrayList<>(Arrays.asList(
                rsyncBinPath,
                "-a",
                "--partial",
                "--info=progress2",
                "--files-from=" + filesFromPath,
                "--password-file=" + passFilePath,
                "--timeout=" + CLIENT_TIMEOUT_S,
                remoteUrl,
                destDir));
    }

    /** argv for the dry-run transfer-size estimate. */
    public static List<String> dryRunArgs(String rsyncBinPath, String passFilePath,
                                          String remoteUrl, String destDir) {
        return new ArrayList<>(Arrays.asList(
                rsyncBinPath,
                "-av",
                "--delete",
                "--dry-run",
                "--stats",
                "--password-file=" + passFilePath,
                "--timeout=" + CLIENT_TIMEOUT_S,
                remoteUrl,
                destDir));
    }
}
