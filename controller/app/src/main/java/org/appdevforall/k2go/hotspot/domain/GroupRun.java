/*
 * ============================================================================
 * Name        : GroupRun.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-545. One run of a Wi-Fi Direct group, from the request to its removal. It is the
 *               one owner of "does this group start, form, run, or leave". Pure JVM: Android is
 *               behind Port. Main thread only.
 *
 *               Android keeps a group that nobody removes, and it refuses to remove one that still
 *               forms or that came up a moment ago. So a stop() while the group forms waits for it
 *               (ENDING), a refusal counts as "gone" only when Android shows no group, and every end
 *               of a run goes through gone().
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** See the file header. */
public final class GroupRun {

    static final int POLLS = 20;                  // x500ms: wait for the group to get its IPv4, or to leave
    static final long POLL_MS = 500;
    static final long START_TIMEOUT_MS = 45_000;  // room for the retries
    static final int CREATE_RETRIES = 2;          // K2GO-641: retry a transient refusal
    static final long CREATE_RETRY_MS = 1500;
    static final long RECHECK_MS = 1000;

    /** What the run needs from Android. Each answer comes one time, on the main thread. */
    public interface Port {
        /** Asks for the group. The answer is null when Android accepts: the group then starts to form. */
        void create(Consumer<Refusal> answer);
        /** Asks to remove the group of this phone. False: Android refuses, also when there is none. */
        void remove(Consumer<Boolean> answer);
        /** Reads the group: null when there is none, or when Android does not show it. */
        void query(Consumer<Group> answer);
        /** Reports group changes through {@link #changed} until {@link #release}. */
        void watch();
        /** The run is over: stop to watch and close the connection to Android. */
        void release();
        void later(long delayMs, Runnable r);
    }

    /** Why Android did not accept the request. */
    public static final class Refusal {
        final String reason;
        final boolean retry;
        public Refusal(String reason, boolean retry) { this.reason = reason; this.retry = retry; }
    }

    /** A group that is there. */
    public static final class Group {
        public final String ssid;
        public final String passphrase;
        /** Null when Android gives no address (yet). */
        public final String ipv4;
        public final int clients;
        /** The channel; 0 when Android does not tell it. */
        public final int frequencyMhz;
        public Group(String ssid, String passphrase, String ipv4, int clients, int frequencyMhz) {
            this.ssid = ssid;
            this.passphrase = passphrase;
            this.ipv4 = ipv4;
            this.clients = clients;
            this.frequencyMhz = frequencyMhz;
        }
    }

    /** One onUp or one onFailed per run, except after a stop(). A failed or lost group is removed first. */
    public interface Listener {
        /** [group] runs. Its address is null when this phone never showed it. */
        void onUp(Group group);
        void onFailed(String reason);
        /** A running group ended on its own (for example: Wi-Fi switched off). */
        void onLost(String reason);
        /** The clients or the channel of the running group can have changed. */
        void onGroup(Group group);
    }

    private enum State { STARTING, FORMING, ENDING, UP, LEAVING, GONE }

    private final Port port;
    private final Listener listener;
    private final List<Runnable> whenGone = new ArrayList<>();
    private State state = State.STARTING;

    public GroupRun(Port port, Listener listener) {
        this.port = port;
        this.listener = listener;
    }

    public void start() {
        // A terminal even if an answer never comes, so the caller never sticks.
        port.later(START_TIMEOUT_MS, () -> { if (state != State.UP) fail("timed out starting the group"); });
        // A group from an earlier run can still be there: clear it first, then create ours.
        remove(POLLS, () -> create(CREATE_RETRIES));
    }

    /** Ends the run, then runs [onGone] when the group is really gone. Safe at any time, also twice. */
    public void stop(Runnable onGone) {
        if (state == State.GONE) { onGone.run(); return; }
        whenGone.add(onGone);
        if (state == State.FORMING) state = State.ENDING;   // endForming() removes the group when it is there
        else if (state == State.STARTING || state == State.UP) tearDown();
    }

    /** Android reported a change of the group or of its clients. */
    public void changed(boolean wifiOff) {
        if (state != State.UP) return;
        if (wifiOff) lost("Wi-Fi was switched off, which stopped the Wi-Fi Direct group");
        else recheck(false);
    }

    private void create(int retriesLeft) {
        if (state != State.STARTING) return;   // stopped mid-start
        state = State.FORMING;
        port.create(refusal -> {
            if (refusal == null) {
                poll(POLLS, retriesLeft);
            } else if (refusal.retry && retriesLeft > 0 && state == State.FORMING) {
                retry(retriesLeft);
            } else {
                fail(refusal.reason);
            }
        });
    }

    private void retry(int retriesLeft) {
        state = State.STARTING;
        port.later(CREATE_RETRY_MS, () -> create(retriesLeft - 1));
    }

    // The group shows its interface and its address a moment after Android accepts the request.
    private void poll(int triesLeft, int retriesLeft) {
        if (state == State.ENDING) { endForming(triesLeft); return; }
        if (state != State.FORMING) return;
        port.query(group -> {
            boolean last = triesLeft <= 0;
            if (state == State.ENDING) {
                endForming(triesLeft);
            } else if (state != State.FORMING) {
                return;
            } else if (group != null && (group.ipv4 != null || last)) {
                // K2GO-641: with no address after all polls, keep the working group.
                state = State.UP;
                port.watch();
                listener.onUp(group);
            } else if (!last) {
                port.later(POLL_MS, () -> poll(triesLeft - 1, retriesLeft));
            } else if (retriesLeft > 0) {
                // K2GO-641: accepted but never formed, a transient right after Wi-Fi comes back on.
                state = State.STARTING;
                remove(POLLS, () -> retry(retriesLeft));
            } else {
                fail("the group started but never formed");
            }
        });
    }

    // Stopped while the group forms. Android 10 to 12 hides the group while Location is off, so the sign
    // that it is there is an accepted removal, not the query.
    private void endForming(int triesLeft) {
        port.remove(accepted -> {
            if (state != State.ENDING) return;
            if (accepted) gone();
            else if (triesLeft <= 0) tearDown();
            else port.later(POLL_MS, () -> { if (state == State.ENDING) endForming(triesLeft - 1); });
        });
    }

    // Only a group that is still missing a moment later counts as lost.
    private void recheck(boolean confirming) {
        if (state != State.UP) return;
        port.query(group -> {
            if (state != State.UP) return;
            if (group != null) listener.onGroup(group);
            else if (confirming) lost("the Wi-Fi Direct group stopped");
            else port.later(RECHECK_MS, () -> recheck(true));
        });
    }

    // The report waits for the removal: the caller then starts another kind of hotspot, and that one
    // cannot start while this group holds the Wi-Fi radio.
    private void fail(String reason) {
        if (state == State.LEAVING || state == State.GONE) return;
        if (state != State.ENDING) whenGone.add(() -> listener.onFailed(reason));
        tearDown();
    }

    // Remove it here too: Android 10 to 12 hides a running group while Location is off.
    private void lost(String reason) {
        whenGone.add(() -> listener.onLost(reason));
        tearDown();
    }

    /** The one removal: runs [then] when Android accepted it or shows no group. A group that never leaves
     *  ends the wait too; the next start or the next app start removes it. A change of state in the
     *  meantime (a stop) ends it: that state has its own removal. */
    private void remove(int triesLeft, Runnable then) {
        final State during = state;
        port.remove(accepted -> {
            if (state != during) return;
            if (accepted) { then.run(); return; }
            port.query(group -> {
                if (state != during) return;
                if (group == null || triesLeft <= 0) then.run();
                else port.later(POLL_MS, () -> { if (state == during) remove(triesLeft - 1, then); });
            });
        });
    }

    /** Ends a run that does not form any more. The release waits: before the answer it aborts the removal (K2GO-470). */
    private void tearDown() {
        state = State.LEAVING;
        remove(POLLS, this::gone);
    }

    private void gone() {
        state = State.GONE;
        port.release();
        List<Runnable> waiting = new ArrayList<>(whenGone);
        whenGone.clear();
        for (Runnable r : waiting) r.run();
    }
}
