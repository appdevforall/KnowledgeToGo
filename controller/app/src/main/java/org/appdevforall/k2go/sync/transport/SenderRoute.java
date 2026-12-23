/*
 * ============================================================================
 * Name        : SenderRoute.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-661. The address that one rsync client run dials to reach the sender. A bind of
 *               the app process to a Network does not pass to a child process, so Android routes rsync
 *               by the default network. On a Wi-Fi with no internet that can be mobile data, and the
 *               copy then never reaches the sender. In that case the run dials a loopback relay
 *               (ShareRelay) whose sockets are on the Network of the sender. In all other cases rsync
 *               dials the sender directly.
 *               Lifecycle: open one per rsync run, and close it when that run ends.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.transport;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.util.Log;

import java.io.Closeable;
import java.io.IOException;

public final class SenderRoute implements Closeable {

    private static final String TAG = "IIAB-SenderRoute";
    /** rsync exit code 10, "error in socket I/O": what a direct run gives for a sender not reached. */
    static final int NOT_REACHED_EXIT = 10;

    private final String host;
    private final int port;
    private final ShareRelay relay;   // null: direct

    private SenderRoute(String host, int port, ShareRelay relay) {
        this.host = host;
        this.port = port;
        this.relay = relay;
    }

    public static SenderRoute open(Context context, String senderHost, int senderPort) throws IOException {
        Network toSender = WifiNetworkBinder.findHostNetwork(context, senderHost);
        ConnectivityManager cm = (ConnectivityManager)
                context.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        if (!needsRelay(toSender, cm == null ? null : cm.getActiveNetwork())) {
            return new SenderRoute(senderHost, senderPort, null);
        }
        ShareRelay relay = new ShareRelay(context, senderHost, senderPort);
        Log.i(TAG, "the default network does not reach the sender: rsync goes through the relay");
        return new SenderRoute("127.0.0.1", relay.localPort(), relay);
    }

    /**
     * A relay only when a network of this phone reaches the sender and it is not the default one. No
     * such network: the sender is on the cable relay (loopback), or behind the default route.
     */
    static boolean needsRelay(Object toSender, Object defaultNetwork) {
        return toSender != null && !toSender.equals(defaultNetwork);
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    /** The exit code of the run. Behind a relay, rsync reads a sender not reached as a refused code. */
    public int exitCode(int rsyncExit) {
        return exitCode(rsyncExit, relay != null && relay.connectFailed());
    }

    static int exitCode(int rsyncExit, boolean notReached) {
        return rsyncExit != 0 && notReached ? NOT_REACHED_EXIT : rsyncExit;
    }

    @Override
    public void close() {
        if (relay != null) relay.close();
    }
}
