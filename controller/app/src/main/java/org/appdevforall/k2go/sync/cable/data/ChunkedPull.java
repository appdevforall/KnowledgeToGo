/*
 * ============================================================================
 * Name        : ChunkedPull.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The Clone receive over Wi-Fi and the cable at once (K2GO-576).
 *               1. A dry-run lists the files to copy. 2. The list is cut into
 *               chunks; a Wi-Fi rsync and a cable rsync each take the next one
 *               (--files-from). A cable that appears later takes the next free
 *               chunk; a path that fails puts its chunk back and the other path
 *               finishes it (--partial keeps what arrived). 3. A last whole-tree
 *               pull with --delete removes extra files and confirms the copy.
 *               rsync stays the only engine; this class only orders the runs.
 *               Lifecycle: Clone starts it and stops it; stop() kills its rsync
 *               processes and deletes its list files. Nothing is persisted.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.cable.data;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.appdevforall.k2go.LogRepository;
import org.appdevforall.k2go.R;
import org.appdevforall.k2go.RsyncManager;
import org.appdevforall.k2go.boxidentity.data.CopyExcludeFiles;
import org.appdevforall.k2go.boxidentity.domain.CopyExcludes;
import org.appdevforall.k2go.sync.cable.domain.ChunkQueue;
import org.appdevforall.k2go.sync.cable.domain.CopyStall;
import org.appdevforall.k2go.sync.cable.domain.DryRunFiles;
import org.appdevforall.k2go.sync.cable.domain.PathLoss;
import org.appdevforall.k2go.sync.cable.domain.TransferChunk;
import org.appdevforall.k2go.sync.domain.CloneStatus;
import org.appdevforall.k2go.sync.domain.CopyId;
import org.appdevforall.k2go.sync.domain.RsyncConfig;
import org.appdevforall.k2go.sync.domain.RsyncOutcome;
import org.appdevforall.k2go.sync.domain.RsyncProgress;
import org.appdevforall.k2go.sync.domain.ShareConfig;
import org.appdevforall.k2go.sync.transport.SecretStore;
import org.appdevforall.k2go.sync.transport.SenderRoute;
import org.appdevforall.k2go.sync.transport.TransportEngine;
import org.appdevforall.k2go.sync.transport.WifiNetworkBinder;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;

public final class ChunkedPull {

    private static final String TAG = "ChunkedPull";
    private static final long CHUNK_BYTES = 64L << 20;
    private static final int CHUNK_FILES = 2000;
    /** With no path left (no Wi-Fi, no cable) the transfer fails after this wait. */
    private static final long NO_PATH_TIMEOUT_MS = 60_000;
    private static final long WIFI_RETRY_MS = 5_000;
    /** rsync exit code 30, "timeout in data send/receive": also what a silent rsync gets here. */
    private static final int SILENT_EXIT = 30;
    /** Refused connects in a row, about 5 s apart, that mean the sender stopped sharing. */
    private static final int REFUSED_TO_STOP = 2;
    /** Seconds the file list waits for a first path (Wi-Fi or cable). */
    private static final int FIRST_PATH_WAIT_S = 10;
    /** K2GO-481: the exit code in the status of a copy that the user cancelled on this phone. */
    private static final int CANCELLED_EXIT = -1;

    /** Where each path connects. The cable port changes when the cable links again. */
    public interface Paths {
        /** Sender address on Wi-Fi, or null when there is no Wi-Fi path. */
        String wifiHost();

        int wifiPort();

        /** Local relay port of the cable, or -1 with no cable link. */
        int cablePort();

        /** The sender said that it stopped sharing. */
        boolean senderStopped();

        /** The Wi-Fi of this phone is on. */
        boolean ownWifiOn();

        /** Bytes per second on each path, averaged over a few seconds. Called about once a second. */
        void onRates(long wifiBytesPerSec, long cableBytesPerSec);
    }

    private final Context app;
    private final ShareConfig config;
    private final String user;
    private final String pass;
    private final String copyId;
    private final String destDir;
    private final Paths paths;
    private final TransportEngine.SyncListener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Process> processes = ConcurrentHashMap.newKeySet();
    private final AtomicLong wifiBytes = new AtomicLong();
    private final AtomicLong cableBytes = new AtomicLong();
    // Bytes of finished chunks per path; with the running chunk this gives each path's total.
    private final AtomicLong wifiDone = new AtomicLong();
    private final AtomicLong cableDone = new AtomicLong();
    private static final int RATE_WINDOW = 5;
    private final long[][] window = new long[RATE_WINDOW][3];   // {time ms, wifi total, cable total}
    private int windowNext;
    private volatile boolean cancelled;
    private volatile int lastFailedExit;
    private volatile boolean wifiRan;
    private volatile boolean cableRan;
    private long lastWifiTry;
    private volatile int refusedInRow;
    private int lastPct;
    private volatile ChunkQueue queue;
    private volatile Thread wifiWorker;
    private volatile Thread cableWorker;
    private File rsyncBin;
    private File passFile;
    private SecretStore secrets;
    /** K2GO-481 (D1): how this copy ended, for the sender. Set once by the end that comes first. */
    private volatile CloneStatus endStatus;
    private boolean statusSent;

    public ChunkedPull(Context app, ShareConfig config, String user, String pass, String copyId,
                       String destDir, Paths paths, TransportEngine.SyncListener listener) {
        this.app = app.getApplicationContext();
        this.config = config;
        this.user = user;
        this.pass = pass;
        this.copyId = copyId;
        this.destDir = destDir;
        this.paths = paths;
        this.listener = listener;
    }

    public void start() {
        Thread t = new Thread(this::run, "clone-chunked-pull");
        t.start();
    }

    public void stop() {
        synchronized (this) {   // with the onWriteStarting call in run()
            cancelled = true;
        }
        ChunkQueue q = queue;
        if (q != null) q.cancel();
        for (Process p : processes) p.destroy();
    }

    private void run() {
        try {
            rsyncBin = new File(app.getApplicationInfo().nativeLibraryDir, "librsync.so");
            secrets = new SecretStore(RsyncManager.secretsDir(app));
            passFile = secrets.writeClientPassword(pass);
            // A Retry starts here with no new probe (K2GO-481, D5): pin the sockets to the network
            // that reaches the sender, as the probe did for the first try.
            if (paths.wifiHost() != null) WifiNetworkBinder.bindToHostNetwork(app, paths.wifiHost());

            List<TransferChunk.FileEntry> files = list();
            if (files == null) {
                if (!cancelled) fail(R.string.k2go_clone_cable_err_list, "file list failed on every path");
                return;
            }
            queue = new ChunkQueue(TransferChunk.plan(files, CHUNK_BYTES, CHUNK_FILES));
            Log.i(TAG, files.size() + " files, " + queue.totalBytes() + " bytes to copy");
            // The list is a dry-run. From here rsync writes into the tree. Under the lock, so that after
            // stop() returns the call has either finished or will not come.
            synchronized (this) {
                if (cancelled) return;
                listener.onWriteStarting();
            }

            long lastPathAt = 0;
            long lastDone = 0;
            CopyStall stall = new CopyStall(CopyStall.LIMIT_MS);
            long lastTick = System.currentTimeMillis();
            while (!cancelled && !queue.isFinished()) {
                if (paths.senderStopped()) {
                    stop();
                    fail(R.string.k2go_clone_cable_err_sender_stopped, "the sender stopped sharing");
                    return;
                }
                startWorkers();
                // K2GO-481: the host answers but nothing listens on the share port. On a router network
                // this is a sender that stopped sharing (or whose app stopped), not a lost link.
                if (refusedInRow >= REFUSED_TO_STOP && !alive(wifiWorker) && !alive(cableWorker)) {
                    stop();
                    fail(R.string.k2go_clone_cable_err_sender_stopped, "the sender port refused " + refusedInRow + " connects");
                    return;
                }
                long now = System.currentTimeMillis();
                long done = queue.doneBytes() + wifiBytes.get() + cableBytes.get();
                // No byte moved for a while (no path, or every path keeps failing): give up instead
                // of retrying forever. Over Wi-Fi only, this is how a stopped sender shows up.
                // A running rsync is a live path (it may be in a slow phase); only time out when no
                // path runs and none could start.
                boolean running = alive(wifiWorker) || alive(cableWorker);
                if (done != lastDone || running || lastPathAt == 0) lastPathAt = now;
                else if (now - lastPathAt > NO_PATH_TIMEOUT_MS) {
                    stop();
                    fail(R.string.k2go_clone_cable_err_no_path, "no data from the sender for "
                            + NO_PATH_TIMEOUT_MS / 1000 + " s");
                    return;
                }
                // K2GO-481: a path that runs but moves no byte (a frozen sender, a chunk that fails
                // again and again) must not wait with no end.
                if (stall.stalled(now, done)) {
                    stop();
                    fail(R.string.k2go_clone_fail_timeout, "no new byte for " + CopyStall.LIMIT_MS / 1000 + " s");
                    return;
                }
                report(done, rates(now));
                lastDone = done;
                lastTick = now;
                Thread.sleep(1000);
            }
            if (cancelled) return;
            finalPass();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // A local error (no rsync program, no cache file), not a lost connection.
            if (!cancelled) fail(R.string.k2go_clone_fail_other, String.valueOf(e));
        } finally {
            paths.onRates(-1, -1);   // no pull: the rows stop showing rates
            CloneStatus end = endStatus;
            if (end == null && cancelled) end = CloneStatus.stopped(copyId, lastPct, CANCELLED_EXIT);
            // A failure shows on this phone first; then the push, before the password file goes.
            if (end != null && !statusSent) pushStatus(end);
            if (secrets != null) secrets.deleteClientPassword();
        }
    }

    /** The dry-run file list, over Wi-Fi first, else over the cable. Null when both fail. */
    private List<TransferChunk.FileEntry> list() throws IOException, InterruptedException {
        // K2GO-481: a Retry starts at once; the cable relay can need a few seconds to come back.
        for (int i = 0; i < FIRST_PATH_WAIT_S && !cancelled && targets().isEmpty(); i++) Thread.sleep(1000);
        for (String[] target : targets()) {
            List<TransferChunk.FileEntry> files = new ArrayList<>();
            int code;
            try (SenderRoute route = route(target)) {
                List<String> args = RsyncConfig.withExcludes(RsyncConfig.listArgs(rsyncBin.getAbsolutePath(),
                        passFile.getAbsolutePath(), url(route), destDir, DryRunFiles.OUT_FORMAT),
                        CopyExcludeFiles.rsync(app).getAbsolutePath(), CopyExcludes.rsyncProtectRules());
                code = route.exitCode(runRsync(args, line -> {
                    TransferChunk.FileEntry e = DryRunFiles.parse(line);
                    if (e != null) files.add(e);
                }, null));
            }
            if (RsyncOutcome.isSuccess(code)) return files;
            lastFailedExit = code;
            Log.w(TAG, "file list over " + target[0] + " failed: exit " + code);
        }
        return null;
    }

    private void startWorkers() {
        // Wi-Fi joins whenever the sender answers on it, also after a cable-only start or a drop.
        long now = System.currentTimeMillis();
        if (!alive(wifiWorker) && paths.wifiHost() != null && now - lastWifiTry >= WIFI_RETRY_MS) {
            lastWifiTry = now;
            // Re-pin to the network that reaches the sender now: after Wi-Fi off/on, the old pinned
            // network is gone and every app socket would fail (rsync has its own SenderRoute).
            // No network reaches it (Wi-Fi off): drop a pin to a network that is gone.
            if (!WifiNetworkBinder.bindToHostNetwork(app, paths.wifiHost())) WifiNetworkBinder.unbind(app);
            Probe p = probe(paths.wifiHost(), paths.wifiPort());
            refusedInRow = p == Probe.REFUSED ? refusedInRow + 1 : 0;
            if (p == Probe.REACHED) {
                wifiRan = true;
                wifiWorker = worker(false);
            }
        }
        if (!alive(cableWorker) && paths.cablePort() > 0) {
            cableRan = true;
            cableWorker = worker(true);
        }
    }

    private Thread worker(boolean cable) {
        Log.i(TAG, "starting the " + (cable ? "cable" : "Wi-Fi") + " path"
                + (cable ? " on 127.0.0.1:" + paths.cablePort() : " to " + paths.wifiHost()));
        Thread t = new Thread(() -> work(cable), cable ? "clone-pull-cable" : "clone-pull-wifi");
        t.start();
        return t;
    }

    /** Takes chunks until the queue is done. The cable path stops at its first failure. */
    private void work(boolean cable) {
        AtomicLong current = cable ? cableBytes : wifiBytes;
        int failures = 0;
        TransferChunk c = null;
        try {
            while (!cancelled && (c = queue.take()) != null) {
                String host = cable ? "127.0.0.1" : paths.wifiHost();
                int port = cable ? paths.cablePort() : paths.wifiPort();
                File list = new File(app.getCacheDir(), "clone-chunk-" + c.id + ".txt");
                int code = -1;
                if (host != null && port > 0) {
                    try (Writer w = new FileWriter(list)) {
                        for (String p : c.paths) w.write(p + "\n");
                    }
                    try (SenderRoute route = SenderRoute.open(app, host, port)) {
                        code = route.exitCode(runRsync(RsyncConfig.chunkArgs(rsyncBin.getAbsolutePath(),
                                passFile.getAbsolutePath(), url(route), destDir, list.getAbsolutePath()),
                                null, current::set));
                    }
                }
                //noinspection ResultOfMethodCallIgnored
                list.delete();
                current.set(0);
                Log.i(TAG, (cable ? "cable" : "Wi-Fi") + " chunk " + c.id + " (" + c.bytes + " bytes) exit " + code);
                if (RsyncOutcome.isSuccess(code)) {
                    (cable ? cableDone : wifiDone).addAndGet(c.bytes);
                    queue.complete(c);
                    failures = 0;
                    lastFailedExit = 0;   // a recovered failure must not name a later one
                } else {
                    queue.requeue(c);
                    lastFailedExit = code;
                    Log.w(TAG, (cable ? "cable" : "Wi-Fi") + " chunk " + c.id + " failed, exit " + code + ", queued again");
                    LogRepository.get().append("[Clone] chunk " + c.id + " failed on "
                            + (cable ? "cable" : "Wi-Fi") + " (exit " + code + "), queued again");
                    if (cable || ++failures >= 2) return;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            // K2GO-661: no list file or no route for this chunk. A chunk that stays taken never finishes.
            if (c != null) queue.requeue(c);
            Log.w(TAG, (cable ? "cable" : "Wi-Fi") + " path stopped: " + e.getMessage());
        }
    }

    /** The whole tree once more with --delete, over Wi-Fi first, else over the cable. */
    private void finalPass() throws IOException, InterruptedException {
        for (String[] target : targets()) {
            int code;
            try (SenderRoute route = route(target)) {
                List<String> args = RsyncConfig.withExcludes(RsyncConfig.clientArgs(rsyncBin.getAbsolutePath(),
                        passFile.getAbsolutePath(), url(route), destDir),
                        CopyExcludeFiles.rsync(app).getAbsolutePath(), CopyExcludes.rsyncProtectRules());
                code = route.exitCode(runRsync(args, null, null));
            }
            if (cancelled) return;
            if (RsyncOutcome.isSuccess(code)) {
                endStatus = CloneStatus.done(copyId);
                // Before onComplete: the receiver then closes the cable link, and a cable-only copy
                // has no other path for the push.
                pushStatus(endStatus);
                statusSent = true;
                main.post(() -> listener.onComplete(app.getString(R.string.rsync_success_complete)));
                return;
            }
            lastFailedExit = code;
            Log.w(TAG, "final pass over " + target[0] + " failed: exit " + code);
        }
        fail(lastFailedExit == SILENT_EXIT ? R.string.k2go_clone_fail_timeout : R.string.k2go_clone_cable_err_check,
                "final pass failed on every path");
    }

    /** Live paths, Wi-Fi first: {host, port}. Wi-Fi only when the sender answers on it. */
    private List<String[]> targets() {
        List<String[]> t = new ArrayList<>();
        if (paths.wifiHost() != null && reachable(paths.wifiHost(), paths.wifiPort())) t.add(new String[]{paths.wifiHost(), String.valueOf(paths.wifiPort())});
        if (paths.cablePort() > 0) t.add(new String[]{"127.0.0.1", String.valueOf(paths.cablePort())});
        return t;
    }

    private SenderRoute route(String[] target) throws IOException {
        return SenderRoute.open(app, target[0], Integer.parseInt(target[1]));
    }

    private String url(SenderRoute route) {
        return RsyncConfig.buildRemoteUrl(user, route.host(), route.port(), config.moduleName);
    }

    /** Runs one rsync; feeds each line and the progress2 byte count. Returns the exit code. */
    private int runRsync(List<String> args, java.util.function.Consumer<String> lines, LongConsumer bytes)
            throws IOException, InterruptedException {
        if (cancelled) return -1;
        ProcessBuilder pb = new ProcessBuilder(args).redirectErrorStream(true);
        Process p = pb.start();
        processes.add(p);
        // K2GO-481: rsync --timeout does not end a receiver whose sender is silent with the link up.
        // An rsync with no output for the stall limit is stopped and reads as an rsync timeout.
        AtomicLong lastLine = new AtomicLong(System.currentTimeMillis());
        AtomicBoolean silent = new AtomicBoolean();
        Thread watch = new Thread(() -> {
            try {
                // Ends by the interrupt in the finally below (Process.isAlive needs API 26).
                while (!Thread.currentThread().isInterrupted()) {
                    Thread.sleep(1000);
                    if (System.currentTimeMillis() - lastLine.get() > CopyStall.LIMIT_MS) {
                        silent.set(true);
                        p.destroy();
                        return;
                    }
                }
            } catch (InterruptedException ignored) {
                // the rsync ended
            }
        }, "clone-rsync-watch");
        watch.start();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            for (String line; (line = r.readLine()) != null; ) {
                lastLine.set(System.currentTimeMillis());
                if (lines != null) lines.accept(line);
                if (bytes != null) {
                    RsyncProgress pr = RsyncProgress.parse(line);
                    if (pr != null) bytes.accept(pr.bytes);
                }
                if (line.startsWith("rsync:") || line.contains("rsync error:") || line.contains("@ERROR:")) {
                    LogRepository.get().append("[Rsync] " + line);
                }
            }
            int code = p.waitFor();
            if (silent.get() && !cancelled) {
                Log.w(TAG, "rsync stopped: no output for " + CopyStall.LIMIT_MS / 1000 + " s (exit " + code + ")");
                return SILENT_EXIT;
            }
            return code;
        } finally {
            watch.interrupt();
            processes.remove(p);
        }
    }

    /**
     * Per-path and total speed over the last RATE_WINDOW seconds. A chunk that finishes moves its
     * bytes from "running" to "done" at once, so a one-second delta would show a false spike.
     */
    private long rates(long now) {
        long[] cur = {now, wifiDone.get() + wifiBytes.get(), cableDone.get() + cableBytes.get()};
        long[] old = window[windowNext];
        window[windowNext] = cur;
        windowNext = (windowNext + 1) % RATE_WINDOW;
        if (old[0] == 0) return 0;
        long ms = Math.max(1, now - old[0]);
        long wifi = Math.max(0, (cur[1] - old[1]) * 1000 / ms);
        long cable = Math.max(0, (cur[2] - old[2]) * 1000 / ms);
        paths.onRates(wifi, cable);
        return wifi + cable;
    }

    private void report(long done, long bytesPerSec) {
        ChunkQueue q = queue;
        long total = q == null ? 0 : q.totalBytes();
        // ADFA-5160: never walk the bar back, also when a failed chunk goes back to the queue.
        int pct = Math.max(lastPct, total > 0 ? (int) Math.min(99, done * 100 / total) : 0);
        lastPct = pct;
        String speed = String.format(Locale.ROOT, "%.1fMB/s", bytesPerSec / 1e6);
        String eta = bytesPerSec > 0 ? RsyncProgress.formatEta(Math.max(0, total - done) / bytesPerSec) : "…";
        main.post(() -> {
            if (!cancelled) listener.onProgress(pct, speed, eta, "");
        });
    }

    /**
     * {@code userText} goes to the screen; {@code detail} and the exit code only to the logs.
     */
    private void fail(int userText, String detail) {
        Log.e(TAG, "clone failed: " + detail + " (last failed exit " + lastFailedExit + ")");
        if (endStatus == null) endStatus = CloneStatus.stopped(copyId, lastPct, lastFailedExit);
        LogRepository.get().append("[Clone] " + detail + " (last failed exit " + lastFailedExit + ")");
        boolean generic = userText == R.string.k2go_clone_cable_err_no_path
                || userText == R.string.k2go_clone_cable_err_list
                || userText == R.string.k2go_clone_fail_timeout;
        int res = generic ? genericRes(userText) : userText;
        String msg = app.getString(res);
        // K2GO-481 (D5): only a refused code or a stopped share needs a new scan for the next try.
        boolean newCode = res == R.string.k2go_clone_fail_refused
                || res == R.string.k2go_clone_cable_err_sender_stopped;
        main.post(() -> listener.onFailed(msg, newCode));
    }

    /**
     * K2GO-481: a generic text ("connection lost", "no file list") gives way to a known cause: first
     * the one that the last rsync exit names, then what this phone knows about its own paths. A
     * stopped sender or a failed final check keeps its own text.
     */
    private int genericRes(int userText) {
        RsyncOutcome.Transfer t = RsyncOutcome.classifyTransfer(lastFailedExit);
        boolean pathDrop = t == RsyncOutcome.Transfer.HOST_DROPPED || t == RsyncOutcome.Transfer.ERROR
                || t == RsyncOutcome.Transfer.COMPLETE;
        if (!pathDrop) return RsyncManager.failureRes(lastFailedExit);
        switch (PathLoss.of(paths.ownWifiOn(), wifiRan, cableRan, paths.cablePort() > 0)) {
            case WIFI_OFF_HERE: return R.string.k2go_clone_fail_wifi_off_here;
            case CABLE_LOST: return R.string.k2go_clone_fail_cable_lost;
            default:
                return t == RsyncOutcome.Transfer.HOST_DROPPED
                        ? RsyncManager.failureRes(lastFailedExit) : userText;
        }
    }

    /**
     * K2GO-481 (decision D1): tell the sender how this copy ended. One try, over the first path
     * that is up. A push that fails is not retried: the sender then sees the lost link. An older
     * sender has no status module and refuses the push; nothing changes for it.
     */
    private void pushStatus(CloneStatus status) {
        if (!CopyId.isValid(status.copyId) || rsyncBin == null || passFile == null) return;
        List<String[]> t = targets();
        if (t.isEmpty()) return;
        // The daemon filters by the name in the file list, so the local file has the module's name.
        File dir = new File(app.getCacheDir(), "clone-status-out");
        File out = new File(dir, CloneStatus.FILE);
        Process p = null;
        try (SenderRoute route = route(t.get(0))) {
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no dir " + dir);
            try (Writer w = new FileWriter(out)) {
                w.write(status.format());
            }
            String url = RsyncConfig.buildRemoteUrl(user, route.host(), route.port(), CloneStatus.MODULE);
            p = new ProcessBuilder(RsyncConfig.statusPushArgs(rsyncBin.getAbsolutePath(),
                    passFile.getAbsolutePath(), out.getAbsolutePath(), url)).redirectErrorStream(true).start();
            StringBuilder said = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String line; (line = r.readLine()) != null; ) {
                    if (said.length() < 300) said.append(line).append(' ');
                }
            }
            int code = p.waitFor();
            Log.i(TAG, "status " + status.state + " to the sender: exit " + code + (code == 0 ? "" : ", " + said));
        } catch (IOException e) {
            Log.w(TAG, "status push failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (p != null) p.destroy();   // no push outlives this copy
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            //noinspection ResultOfMethodCallIgnored
            dir.delete();
        }
    }

    private enum Probe { REACHED, REFUSED, NO_ANSWER }

    private static boolean reachable(String host, int port) {
        return probe(host, port) == Probe.REACHED;
    }

    /** One connect to the share port. REFUSED: the host is up, and no program listens on the port. */
    private static Probe probe(String host, int port) {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress(host, port), 1500);
            return Probe.REACHED;
        } catch (java.net.ConnectException e) {
            String m = String.valueOf(e.getMessage());
            return m.contains("ECONNREFUSED") || m.contains("Connection refused") ? Probe.REFUSED : Probe.NO_ANSWER;
        } catch (IOException e) {
            return Probe.NO_ANSWER;
        }
    }

    private static boolean alive(Thread t) {
        return t != null && t.isAlive();
    }
}
