/*
 * ============================================================================
 * Name        : CloneMark.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : What the install marker says about a Clone receive (K2GO-481,
 *               decisions 1 and 9). The marker stays the one owner; this
 *               class only writes and reads its Clone part.
 *               Live:   line 1 = the launch token, line 2 = "CLONE <ID>".
 *               Failed: line 1 = "DAMAGED:CLONE:<ID>:<cause>".
 *               A live receive whose process died reads as a failed copy
 *               with the cause "killed": the tree is partly replaced, the
 *               same as an in-session failure. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.domain;

public final class CloneMark {

    /** Line 1 of a copy that did not finish. Also the whole token of an older version. */
    public static final String DAMAGED_PREFIX = "DAMAGED:CLONE";
    private static final String LIVE = "CLONE";

    public static final String CAUSE_KILLED = "killed";
    public static final String CAUSE_FAILED = "failed";
    public static final String CAUSE_CANCELLED = "cancelled";

    private CloneMark() {
    }

    /** Line 2 while a receive runs. */
    public static String liveLine(String copyId) {
        return CopyId.isValid(copyId) ? LIVE + " " + copyId : LIVE;
    }

    /** Line 1 when a receive stopped and left the tree partly replaced. */
    public static String damagedToken(String copyId, String cause) {
        return DAMAGED_PREFIX + ":" + (CopyId.isValid(copyId) ? copyId : "") + ":" + safeCause(cause);
    }

    /** True when the marker names a Clone receive that did not finish. */
    public static boolean damaged(String token, String line2, String liveToken) {
        if (token == null) return false;
        if (token.startsWith(DAMAGED_PREFIX)) return true;
        return !token.equals(liveToken) && isLiveLine(line2);
    }

    /** The copy ID in the marker, or null. */
    public static String copyId(String token, String line2) {
        String id = null;
        if (token != null && token.startsWith(DAMAGED_PREFIX + ":")) {
            String[] p = token.split(":", -1);
            if (p.length >= 3) id = p[2];
        } else if (isLiveLine(line2) && line2.length() > LIVE.length()) {
            id = line2.substring(LIVE.length()).trim();
        }
        return CopyId.isValid(id) ? id : null;
    }

    /** Why the copy did not finish, or null when the marker names no failed copy. */
    public static String cause(String token, String line2, String liveToken) {
        if (!damaged(token, line2, liveToken)) return null;
        if (!token.startsWith(DAMAGED_PREFIX)) return CAUSE_KILLED;
        String[] p = token.split(":", -1);
        return p.length >= 4 && !p[3].isEmpty() ? safeCause(p[3]) : CAUSE_FAILED;
    }

    private static boolean isLiveLine(String line2) {
        return line2 != null && (line2.equals(LIVE) || line2.startsWith(LIVE + " "));
    }

    private static String safeCause(String cause) {
        return cause != null && cause.matches("[a-z_]{1,24}") ? cause : CAUSE_FAILED;
    }
}
