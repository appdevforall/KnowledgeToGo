package org.appdevforall.k2go.diskguard.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import io.sentry.Sentry;
import io.sentry.SentryEvent;
import io.sentry.SentryLevel;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * K2GO-386: the disk-guard event keeps its level, tags and extras in global hub mode, the mode that
 * Sentry uses on Android. beforeSend keeps the event and drops it, so nothing goes on the network.
 */
public class DiskGuardReporterTest {

    private SentryEvent last;

    @Before
    public void setUp() {
        Sentry.init(options -> {
            options.setDsn("https://public@example.invalid/1");
            options.setBeforeSend((event, hint) -> {
                last = event;
                return null;
            });
        }, true);
    }

    @After
    public void tearDown() {
        Sentry.close();
    }

    @Test
    public void eventKeepsLevelTagsAndExtras() {
        DiskGuardReporter.report("low_disk", "contained", 1610612736L, true, 2048L, 1, "");

        assertNotNull(last);
        assertEquals("K2GO-386 disk-guard contained", last.getMessage().getFormatted());
        assertEquals(SentryLevel.WARNING, last.getLevel());
        assertEquals("disk_guard", last.getTag("event"));
        assertEquals("contained", last.getTag("action"));
        assertEquals("low_disk", last.getTag("source"));
        assertEquals("true", last.getTag("reaped"));
        assertEquals("1610612736", last.getExtra("floor_bytes"));
        assertEquals("2048", last.getExtra("reclaimed_bytes"));
        assertEquals("1", last.getExtra("trip_or_streak"));
        assertEquals("", last.getExtra("firehose_paths"));
    }

    @Test
    public void fieldsDoNotLeakIntoALaterEvent() {
        DiskGuardReporter.report("firehose", "contained_firehose", 0L, true, 0L, 2, "var/log/a.log");
        Sentry.captureMessage("later");

        assertNotNull(last);
        assertNull(last.getTag("event"));
        assertNull(last.getExtra("firehose_paths"));
    }
}
