/*
 * ============================================================================
 * Name        : CloneStatus.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The one message from the receiver to the sender of a Clone
 *               copy (K2GO-481, decision D1). The receiver pushes one line to
 *               a write-only module of the sender's daemon when its copy ends:
 *               "state=done id=K7MF pct=100 exit=0" or
 *               "state=stopped id=K7MF pct=63 exit=12".
 *               "Complete" is then a fact from the receiver, not a guess from
 *               the sender's log. The sender reads a file that another phone
 *               wrote, so parse() accepts only this exact form. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CloneStatus {

    /** The daemon module that takes the status, and the one file name in it. */
    public static final String MODULE = "k2go_status";
    public static final String FILE = "status";
    /** A status line is short. A larger file is not a status. */
    public static final int MAX_BYTES = 128;

    public enum State { DONE, STOPPED }

    private static final Pattern LINE = Pattern.compile(
            "state=(done|stopped) id=([A-Z0-9]{4}) pct=(\\d{1,3}) exit=(-?\\d{1,4})");

    public final State state;
    public final String copyId;
    public final int pct;
    public final int exit;

    private CloneStatus(State state, String copyId, int pct, int exit) {
        this.state = state;
        this.copyId = copyId;
        this.pct = pct;
        this.exit = exit;
    }

    public static CloneStatus done(String copyId) {
        return new CloneStatus(State.DONE, copyId, 100, 0);
    }

    /** {@code pct} is clamped to 0..99: a stopped copy is not complete. */
    public static CloneStatus stopped(String copyId, int pct, int exit) {
        return new CloneStatus(State.STOPPED, copyId, Math.max(0, Math.min(99, pct)), exit);
    }

    public String format() {
        return "state=" + (state == State.DONE ? "done" : "stopped") + " id=" + copyId
                + " pct=" + pct + " exit=" + exit + "\n";
    }

    /** The status in {@code text}, or null when it is not exactly one valid status line. */
    public static CloneStatus parse(String text) {
        if (text == null || text.length() > MAX_BYTES) return null;
        Matcher m = LINE.matcher(text.trim());
        if (!m.matches() || !CopyId.isValid(m.group(2))) return null;
        int pct = Integer.parseInt(m.group(3));
        if (pct > 100) return null;
        State state = m.group(1).equals("done") ? State.DONE : State.STOPPED;
        if ((state == State.DONE) != (pct == 100)) return null;
        return new CloneStatus(state, m.group(2), pct, Integer.parseInt(m.group(4)));
    }
}
