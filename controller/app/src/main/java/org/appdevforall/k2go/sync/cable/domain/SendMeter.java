/*
 * ============================================================================
 * Name        : SendMeter.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : The bytes that the sharing phone sent on one path (Wi-Fi or
 *               the cable) and its average speed (K2GO-481, decision D3: no
 *               percent). The daemon log has one "send <bytes>" line per file
 *               when the file is complete, so a live speed inside one big file
 *               is not known: the speed is the average from the first session
 *               of the copy to the last file sent. Times come from the log
 *               lines, not from when the app read them. Pure JVM.
 * ============================================================================
 */
package org.appdevforall.k2go.sync.cable.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SendMeter {

    /** Below this time an average is noise: no speed yet. */
    public static final long MIN_SECONDS = 5;

    // "2026/11/19 12:26:14 [8754] ..."
    private static final Pattern TIME = Pattern.compile("^(\\d{4})/(\\d{2})/(\\d{2}) (\\d{2}):(\\d{2}):(\\d{2}) ");

    private long bytes;
    private long firstSec = -1;
    private long lastSec = -1;

    /** A session of the copy started on this path. */
    public void sessionStart(long sec) {
        if (sec >= 0 && firstSec < 0) firstSec = sec;
    }

    /** A file of {@code n} bytes was sent on this path. */
    public void sent(long n, long sec) {
        if (n > 0) bytes += n;
        if (sec >= 0) {
            if (firstSec < 0) firstSec = sec;
            lastSec = Math.max(lastSec, sec);
        }
    }

    public long bytes() {
        return bytes;
    }

    /** Average bytes per second, or -1 when less than {@link #MIN_SECONDS} of the copy is known. */
    public long rate() {
        long d = lastSec - firstSec;
        return firstSec >= 0 && d >= MIN_SECONDS ? bytes / d : -1;
    }

    public void reset() {
        bytes = 0;
        firstSec = -1;
        lastSec = -1;
    }

    /** Seconds since 1970 (as UTC; only differences count) of a daemon log line, or -1. */
    public static long logSeconds(String line) {
        Matcher m = TIME.matcher(line);
        if (!m.find()) return -1;
        long days = daysFromCivil(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                Integer.parseInt(m.group(3)));
        return days * 86_400L + Integer.parseInt(m.group(4)) * 3_600L
                + Integer.parseInt(m.group(5)) * 60L + Integer.parseInt(m.group(6));
    }

    // Days since 1970-01-01 of a date in the proleptic Gregorian calendar (H. Hinnant's algorithm).
    // java.time needs API 26; minSdk is 24.
    private static long daysFromCivil(int y, int m, int d) {
        y -= m <= 2 ? 1 : 0;
        long era = (y >= 0 ? y : y - 399) / 400;
        long yoe = y - era * 400;
        long doy = (153L * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146_097 + doe - 719_468;
    }
}
