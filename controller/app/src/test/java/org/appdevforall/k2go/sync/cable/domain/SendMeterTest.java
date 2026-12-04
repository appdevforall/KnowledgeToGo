package org.appdevforall.k2go.sync.cable.domain;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SendMeterTest {

    @Test
    public void logTimeCountsAcrossMidnightAndMonths() {
        long a = SendMeter.logSeconds("2026/11/30 23:59:58 [1] send 10");
        long b = SendMeter.logSeconds("2026/12/01 00:00:03 [1] send 10");
        assertEquals(5, b - a);
        assertEquals(0, SendMeter.logSeconds("1970/01/01 00:00:00 [1] x"));
        assertEquals(-1, SendMeter.logSeconds("[1] send 10"));
    }

    @Test
    public void rateIsTheAverageFromTheFirstSession() {
        SendMeter m = new SendMeter();
        m.sessionStart(100);
        m.sent(40_000_000, 104);
        assertEquals(-1, m.rate());   // under MIN_SECONDS: no speed yet
        m.sent(60_000_000, 110);
        assertEquals(100_000_000, m.bytes());
        assertEquals(10_000_000, m.rate());
    }

    @Test
    public void resetStartsANewCopy() {
        SendMeter m = new SendMeter();
        m.sessionStart(100);
        m.sent(5, 200);
        m.reset();
        assertEquals(0, m.bytes());
        assertEquals(-1, m.rate());
    }
}
