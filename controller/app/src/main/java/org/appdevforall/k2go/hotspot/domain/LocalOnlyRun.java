/*
 * ============================================================================
 * Name        : LocalOnlyRun.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-545. The one owner of the LocalOnlyHotspot, from the request to its end. GroupRun
 *               does the same for the Wi-Fi Direct group. Pure JVM: Android is behind Port. Main
 *               thread only.
 *
 *               Android answers a request later, and it cannot take one back. So a stop() before the
 *               answer closes the hotspot when it comes up, and a start() before the answer waits for
 *               that same answer.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.domain;

import java.util.ArrayList;
import java.util.List;

/** @param <R> the reservation that Android gives for a hotspot that is up */
public final class LocalOnlyRun<R> {

    public interface Port<R> {
        void request(Answer<R> answer);
        void close(R reservation);
    }

    /** What Android says about one request. */
    public interface Answer<R> {
        void started(R reservation);
        void stopped();
        void failed(int reason);
    }

    public interface Listener<R> {
        void onUp(R reservation);
        /** Android stopped it. */
        void onStopped();
        void onFailed(int reason);
    }

    private final Port<R> port;
    private Listener<R> wanted;     // null: nobody wants the hotspot now
    private Answer<R> request;      // the request that Android works on or that is up
    private R open;                 // set while it is up
    // Android closes a reservation again when the garbage collector takes it, and on Android 9 that stops
    // the hotspot that runs then, with no message to the app. So a used reservation stays referenced.
    private final List<R> used = new ArrayList<>();

    public LocalOnlyRun(Port<R> port) { this.port = port; }

    public void start(Listener<R> listener) {
        if (open != null) letGo();
        wanted = listener;
        if (request != null) return;   // the answer to the earlier request serves this start too
        request = new Answer<R>() {
            @Override public void started(R reservation) {
                if (request != this) return;
                open = reservation;
                if (wanted == null) letGo();
                else wanted.onUp(reservation);
            }

            @Override public void stopped() {
                if (request != this) return;
                Listener<R> l = end();
                if (l != null) l.onStopped();
            }

            @Override public void failed(int reason) {
                if (request != this) return;
                Listener<R> l = end();
                if (l != null) l.onFailed(reason);
            }
        };
        port.request(request);
    }

    /** Nobody wants the hotspot any more. Safe at any time, also twice. */
    public void stop() {
        wanted = null;
        if (open != null) letGo();
    }

    private Listener<R> end() {
        Listener<R> l = wanted;
        wanted = null;
        if (open != null) letGo();
        request = null;
        return l;
    }

    private void letGo() {
        R r = open;
        open = null;
        request = null;
        used.add(r);
        port.close(r);
    }
}
