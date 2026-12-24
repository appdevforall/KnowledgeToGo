/*
 * ============================================================================
 * Name        : GroupRunTest.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-545. GroupRun against a fake Android that, like the real one, refuses to remove a
 *               group that still forms or that came up a moment ago (seen on Android 16), and keeps a
 *               group that nobody removes.
 * ============================================================================
 */
package org.appdevforall.k2go.hotspot.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.Consumer;

public final class GroupRunTest {

    private static final long FORM_MS = 700;
    private static final long SETTLE_MS = 60;

    private static final class FakeAndroid implements GroupRun.Port {
        private long now;
        private long seq;
        private final PriorityQueue<long[]> order =
                new PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        private final List<Runnable> tasks = new ArrayList<>();
        final List<GroupRun.Refusal> refusals = new ArrayList<>();
        boolean groupUp;
        long removableAt;
        boolean stuck;
        boolean hidden;
        boolean formsNever;
        String ip = "192.168.49.1";
        int clients;
        int mhz = 5180;
        int released;

        @Override public void create(Consumer<GroupRun.Refusal> answer) {
            assertEquals("a call after the release", 0, released);
            later(10, () -> {
                if (!refusals.isEmpty()) { answer.accept(refusals.remove(0)); return; }
                if (!formsNever) later(FORM_MS, () -> { groupUp = true; removableAt = now + SETTLE_MS; });
                answer.accept(null);
            });
        }
        @Override public void remove(Consumer<Boolean> answer) {
            assertEquals("a call after the release", 0, released);
            later(10, () -> {
                boolean accepted = groupUp && now >= removableAt && !stuck;
                if (accepted) groupUp = false;
                answer.accept(accepted);
            });
        }
        @Override public void query(Consumer<GroupRun.Group> answer) {
            assertEquals("a call after the release", 0, released);
            later(1, () -> answer.accept(groupUp && !hidden
                    ? new GroupRun.Group("DIRECT-K2GO-774", "pass", ip, clients, mhz) : null));
        }
        @Override public void watch() { }
        @Override public void release() { released++; }
        @Override public void later(long delayMs, Runnable r) {
            order.add(new long[] {now + delayMs, seq++, tasks.size()});
            tasks.add(r);
        }
        void runFor(long ms) {
            long end = now + ms;
            while (!order.isEmpty() && order.peek()[0] <= end) {
                long[] t = order.poll();
                now = t[0];
                tasks.get((int) t[2]).run();
            }
            now = end;
        }
    }

    private final FakeAndroid android = new FakeAndroid();
    private final List<String> events = new ArrayList<>();
    private final GroupRun run = new GroupRun(android, new GroupRun.Listener() {
        @Override public void onUp(GroupRun.Group g) { events.add("up " + g.ipv4); }
        @Override public void onFailed(String reason) { events.add("failed groupUp=" + android.groupUp); }
        @Override public void onLost(String reason) { events.add("lost groupUp=" + android.groupUp); }
        @Override public void onGroup(GroupRun.Group g) { events.add("clients " + g.clients + " on " + g.frequencyMhz); }
    });

    private void stop() { run.stop(() -> events.add("gone")); }

    /** The defect: the group came up after the stop, and nobody removed it. */
    @Test public void aStopAtAnyMomentOfTheStart_leavesNoGroup() {
        for (long at = 0; at <= 1500; at += 5) {
            FakeAndroid a = new FakeAndroid();
            boolean[] gone = {false};
            GroupRun r = new GroupRun(a, new GroupRun.Listener() {
                @Override public void onUp(GroupRun.Group g) { }
                @Override public void onFailed(String reason) { }
                @Override public void onLost(String reason) { }
                @Override public void onGroup(GroupRun.Group g) { }
            });
            r.start();
            a.runFor(at);
            r.stop(() -> gone[0] = true);
            a.runFor(60_000);
            assertFalse("group left after a stop at " + at + " ms", a.groupUp);
            assertTrue("stop at " + at + " ms never ended", gone[0]);
            assertEquals(1, a.released);
        }
    }

    @Test public void aChangeOfTheGroup_reportsItsClientsAndItsChannel() {
        run.start();
        android.runFor(2000);
        events.clear();
        android.clients = 1;
        android.mhz = 2437;
        run.changed(false);
        android.runFor(100);
        assertEquals(List.of("clients 1 on 2437"), events);
    }

    /** Else the removal of a stopped run can hit the group of the next run. */
    @Test public void aStopDuringTheFirstRemoval_endsThatRemoval() {
        android.groupUp = true;
        android.removableAt = 3000;
        run.start();
        android.runFor(700);
        stop();
        android.runFor(60_000);
        assertEquals(List.of("gone"), events);
        assertFalse(android.groupUp);
    }

    @Test public void theEndIsReportedOnlyWhenTheGroupIsGone() {
        run.start();
        android.runFor(100);   // it forms
        run.stop(() -> events.add("gone groupUp=" + android.groupUp));
        assertTrue(events.isEmpty());
        android.runFor(60_000);
        assertEquals(List.of("gone groupUp=false"), events);
    }

    /** Android 10 to 12 with Location off: the group that forms is there, but Android does not show it. */
    @Test public void aStopWhileAHiddenGroupForms_removesItAtOnce() {
        android.hidden = true;
        run.start();
        android.runFor(100);
        stop();
        android.runFor(2000);
        assertEquals(List.of("gone"), events);
        assertFalse(android.groupUp);
    }

    @Test public void aSecondStopWaitsForTheSameEnd() {
        run.start();
        android.runFor(2000);
        stop();
        stop();
        assertEquals(List.of("up 192.168.49.1"), events);
        android.runFor(100);
        stop();   // already gone: at once
        assertEquals(List.of("up 192.168.49.1", "gone", "gone", "gone"), events);
    }

    @Test public void aStopWhileTheGroupNeverForms_ends() {
        android.formsNever = true;
        run.start();
        android.runFor(100);
        stop();
        android.runFor(60_000);
        assertEquals(List.of("gone"), events);
    }

    @Test public void aGroupOfAnEarlierRunIsRemovedBeforeTheNewOne() {
        android.groupUp = true;
        android.removableAt = 1200;
        run.start();
        android.runFor(1100);
        assertTrue(events.isEmpty());
        android.runFor(5000);
        assertEquals(List.of("up 192.168.49.1"), events);
    }

    @Test public void aGroupThatNeverLeaves_doesNotBlockTheCaller() {
        run.start();
        android.runFor(2000);
        android.stuck = true;
        stop();
        android.runFor(60_000);
        assertEquals(List.of("up 192.168.49.1", "gone"), events);
    }

    @Test public void aRunningGroupThatAndroidHides_isRemovedBeforeItCountsAsLost() {
        run.start();
        android.runFor(2000);
        android.hidden = true;
        run.changed(false);
        android.runFor(5000);
        assertEquals(List.of("up 192.168.49.1", "lost groupUp=false"), events);
    }

    @Test public void aTransientRefusalIsTriedAgain() {
        android.refusals.add(new GroupRun.Refusal("busy", true));
        run.start();
        android.runFor(5000);
        assertEquals(List.of("up 192.168.49.1"), events);
    }

    @Test public void aPermanentRefusalFailsAtOnce() {
        android.refusals.add(new GroupRun.Refusal("unsupported", false));
        run.start();
        android.runFor(100);
        assertEquals(List.of("failed groupUp=false"), events);
        android.runFor(60_000);
        assertEquals(1, events.size());
    }

    @Test public void aGroupThatNeverForms_failsOneTime() {
        android.formsNever = true;
        run.start();
        android.runFor(120_000);
        assertEquals(List.of("failed groupUp=false"), events);
    }

    @Test public void aGroupWithNoAddressIsKept() {
        android.ip = null;
        run.start();
        android.runFor(60_000);
        assertEquals(List.of("up null"), events);
        assertTrue(android.groupUp);
    }
}
