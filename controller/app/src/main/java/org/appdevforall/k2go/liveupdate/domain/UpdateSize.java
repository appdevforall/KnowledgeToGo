/*
 * ============================================================================
 * Name        : UpdateSize.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-682. The size of the next update of a module, as the box gives it before any
 *               download (GET /<type>/size), and the one rule for what the app shows before an update on
 *               mobile data: "already up to date" with no download, the size with Continue / Not now, or
 *               the usual mobile data question when the size is not known (an older box, no answer).
 *               The box is the one source of the size: the app keeps no copy. Pure JVM, unit-tested.
 * ============================================================================
 */
package org.appdevforall.k2go.liveupdate.domain;

public final class UpdateSize {

    /** What to show before an update on a metered network. */
    public enum Ask { UP_TO_DATE, SIZE, NO_SIZE }

    private static final UpdateSize UNKNOWN = new UpdateSize(false, 0L);

    public final boolean upToDate;
    /** The bytes to download; 0 when not known. */
    public final long bytes;

    private UpdateSize(boolean upToDate, long bytes) {
        this.upToDate = upToDate;
        this.bytes = bytes;
    }

    public static UpdateSize unknown() { return UNKNOWN; }

    /** The answer of the box: {@code bytes} below 1 is "not known"; up to date needs no bytes. */
    public static UpdateSize of(boolean upToDate, long bytes) {
        return new UpdateSize(upToDate, upToDate ? 0L : Math.max(0L, bytes));
    }

    public Ask ask() {
        if (upToDate) return Ask.UP_TO_DATE;
        return bytes > 0 ? Ask.SIZE : Ask.NO_SIZE;
    }
}
