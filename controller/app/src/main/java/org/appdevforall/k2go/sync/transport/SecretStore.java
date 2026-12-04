/*
 * ============================================================================
 * Name        : SecretStore.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Owns the on-disk rsync secrets for the Share feature: the server
 *               "rsyncd.secrets" (user:pass) and the client password file, each
 *               written owner-only. Centralizes the previously scattered writes
 *               in RsyncManager and adds clear() so secrets do not outlive a
 *               session (tech-debt S11: server secrets were never deleted on
 *               stop; client passfile leak). No android.* — a plain directory is
 *               passed in (the app uses RsyncManager.secretsDir). Share-export,
 *               S14 step 3. K2GO-481: one client file per write, and clear()
 *               deletes only the files of its own store.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.transport;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;

public final class SecretStore {

    private static final String SERVER_SECRETS = "rsyncd.secrets";
    private static final String CLIENT_PREFIX = "rsync_client";
    private static final String CLIENT_SUFFIX = ".pass";

    private final File dir;
    /** The client password files that this store wrote and did not delete yet. */
    private final List<File> clientFiles = new ArrayList<>();

    public SecretStore(File dir) {
        this.dir = dir;
    }

    /** Writes the daemon's {@code user:pass} secrets file (owner-only). */
    public File writeServerSecrets(String user, String pass) throws IOException {
        return writeOwnerOnly(new File(dir, SERVER_SECRETS), user + ":" + pass);
    }

    /**
     * Writes a client password file (owner-only). K2GO-481: each call gets its own file, so a
     * size check that ends cannot delete the file of a copy that still runs.
     */
    public File writeClientPassword(String pass) throws IOException {
        File f = writeOwnerOnly(File.createTempFile(CLIENT_PREFIX, CLIENT_SUFFIX, dir), pass);
        synchronized (clientFiles) {
            clientFiles.add(f);
        }
        return f;
    }

    /** Deletes the client password files of this store (call once a transfer/dry-run finishes). */
    public void deleteClientPassword() {
        synchronized (clientFiles) {
            for (File f : clientFiles) delete(f);
            clientFiles.clear();
        }
    }

    /** S11: removes the secrets of this store (call on stop). */
    public void clear() {
        delete(new File(dir, SERVER_SECRETS));
        deleteClientPassword();
    }

    /** K2GO-481: removes all secrets in the directory, also those of a process that died. */
    public void clearAll() {
        delete(new File(dir, SERVER_SECRETS));
        File[] left = dir.listFiles((d, name) -> name.startsWith(CLIENT_PREFIX) && name.endsWith(CLIENT_SUFFIX));
        if (left != null) for (File f : left) delete(f);
    }

    private static void delete(File f) {
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static File writeOwnerOnly(File f, String content) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(f);
             PrintWriter pw = new PrintWriter(fos)) {
            pw.print(content);
            pw.flush();
        }
        // Restrict to the owner: clear all, then grant owner read/write.
        f.setExecutable(false, false);
        f.setReadable(false, false);
        f.setWritable(false, false);
        f.setReadable(true, true);
        f.setWritable(true, true);
        return f;
    }
}
