/*
 * ============================================================================
 * Name        : LocalOnlyRunTest.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-545. LocalOnlyRun against a fake Android that answers a request later, and that
 *               stops the running hotspot when the garbage collector takes an old reservation (seen on
 *               Android 9).
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

public final class LocalOnlyRunTest {

    private static final class FakeAndroid implements LocalOnlyRun.Port<Object> {
        LocalOnlyRun.Answer<Object> asked;
        boolean up;
        int requests;
        WeakReference<Object> last;

        @Override public void request(LocalOnlyRun.Answer<Object> answer) { requests++; asked = answer; }
        @Override public void close(Object reservation) { up = false; }

        void comesUp() {
            Object reservation = new Object();
            last = new WeakReference<>(reservation);
            up = true;
            asked.started(reservation);
        }
    }

    private static final class Screen implements LocalOnlyRun.Listener<Object> {
        final List<String> events = new ArrayList<>();
        @Override public void onUp(Object reservation) { events.add("up"); }
        @Override public void onStopped() { events.add("stopped"); }
        @Override public void onFailed(int reason) { events.add("failed " + reason); }
    }

    private final FakeAndroid android = new FakeAndroid();
    private final LocalOnlyRun<Object> run = new LocalOnlyRun<>(android);
    private final Screen screen = new Screen();

    @Test public void aStopBeforeTheAnswerClosesTheHotspotWhenItComesUp() {
        run.start(screen);
        run.stop();
        android.comesUp();
        assertFalse(android.up);
        assertTrue(screen.events.isEmpty());
    }

    @Test public void aStartBeforeTheAnswerOfAStoppedOneUsesThatAnswer() {
        run.start(screen);
        run.stop();
        Screen second = new Screen();
        run.start(second);
        assertEquals(1, android.requests);   // Android refuses a second request while one is open
        android.comesUp();
        assertTrue(android.up);
        assertEquals("[up]", second.events.toString());
        assertTrue(screen.events.isEmpty());
    }

    @Test public void eachRunAsksAgainAndIgnoresTheAnswersOfTheOneBefore() {
        run.start(screen);
        android.comesUp();
        LocalOnlyRun.Answer<Object> old = android.asked;
        run.stop();
        run.start(screen);
        android.comesUp();
        old.stopped();
        assertEquals(2, android.requests);
        assertTrue(android.up);
        assertEquals("[up, up]", screen.events.toString());
    }

    @Test public void aStopByAndroidAndAFailureReachTheScreenAndLetItStartAgain() {
        run.start(screen);
        android.comesUp();
        android.asked.stopped();
        run.start(screen);
        android.asked.failed(3);
        run.start(screen);
        assertEquals("[up, stopped, failed 3]", screen.events.toString());
        assertEquals(3, android.requests);
    }

    @Test public void anOldReservationIsNeverLeftToTheGarbageCollector() {
        run.start(screen);
        android.comesUp();
        WeakReference<Object> closedByUs = android.last;
        run.stop();
        run.start(screen);
        android.comesUp();
        WeakReference<Object> stoppedByAndroid = android.last;
        android.asked.stopped();
        System.gc();
        assertNotNull(closedByUs.get());
        assertNotNull(stoppedByAndroid.get());
        run.stop();   // keeps the run reachable up to here
    }
}
