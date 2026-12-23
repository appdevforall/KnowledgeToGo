package org.appdevforall.k2go.auth.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** K2GO-671: the stored state of the fresh-box job, from the install to the card. */
public class FreshBoxLedgerTest {

    private static FreshBoxLedger fresh() {
        return FreshBoxLedger.armed(Arrays.asList("calibre", "kolibri", "forgejo"));
    }

    @Test public void theInstallMakesEveryServiceDueAndNoResultWaits() {
        FreshBoxLedger l = fresh();
        assertEquals(Arrays.asList("calibre", "kolibri", "forgejo"), l.due());
        assertFalse(l.hasResult());
        assertNull(l.outcome());
    }

    @Test public void allConfirmedGivesTheProtectedCard() {
        FreshBoxLedger l = fresh();
        l.confirm("calibre");
        l.confirm("kolibri");
        l.drop("forgejo");   // not installed
        assertTrue(l.due().isEmpty());
        assertNull("nothing shows before the job publishes", l.outcome());
        l.publish();
        assertTrue(l.outcome().secure.allConfirmed());
        assertEquals(Arrays.asList("calibre", "kolibri"), l.outcome().secure.confirmed);
    }

    @Test public void aFailedServiceStaysDueAndTheCardNamesIt() {
        FreshBoxLedger l = fresh();
        l.confirm("calibre");
        l.fail("kolibri");
        l.drop("forgejo");
        l.publish();
        assertEquals(Arrays.asList("kolibri"), l.due());
        assertFalse(l.outcome().secure.allConfirmed());
        assertEquals(Arrays.asList("kolibri"), l.outcome().secure.notConfirmed);
    }

    @Test public void aFailureLeavesTheJobAfterTheLastStart() {
        FreshBoxLedger l = fresh();
        for (int i = 1; i < FreshBoxSecuring.MAX_FAILED_STARTS; i++) {
            l.fail("kolibri");
            assertTrue(l.due().contains("kolibri"));
        }
        l.fail("kolibri");
        assertFalse(l.due().contains("kolibri"));
        assertTrue(l.failed().contains("kolibri"));
    }

    @Test public void aLaterConfirmClearsTheFailure() {
        FreshBoxLedger l = fresh();
        l.fail("kolibri");
        l.confirm("kolibri");
        assertFalse(l.failed().contains("kolibri"));
        assertFalse(l.failedStarts().containsKey("kolibri"));
        assertFalse(l.due().contains("kolibri"));
    }

    @Test public void aMismatchHasItsOwnNotice() {
        FreshBoxLedger l = fresh();
        l.mismatch("forgejo");
        l.publish();
        assertFalse(l.due().contains("forgejo"));
        assertEquals(Collections.singletonList("forgejo"), l.outcome().mismatch);
    }

    @Test public void nothingToSayPublishesNothing() {
        FreshBoxLedger l = fresh();
        l.drop("calibre");
        l.drop("kolibri");
        l.drop("forgejo");
        l.publish();
        assertNull(l.outcome());
    }

    @Test public void theCardShowsOnceAndADueServiceCanSpeakAgain() {
        FreshBoxLedger l = fresh();
        l.confirm("calibre");
        l.fail("kolibri");
        l.publish();
        l.shown();
        assertNull(l.outcome());
        assertEquals(Arrays.asList("kolibri", "forgejo"), l.due());
        l.confirm("kolibri");
        l.publish();
        assertEquals(Collections.singletonList("kolibri"), l.outcome().secure.confirmed);
    }

    @Test public void aNewInstallDropsAnOldResult() {
        FreshBoxLedger l = fresh();
        l.confirm("calibre");
        l.publish();
        FreshBoxLedger again = FreshBoxLedger.armed(Arrays.asList("calibre", "kolibri", "forgejo"));
        assertNull(again.outcome());
        assertEquals(3, again.due().size());
    }

    @Test public void theStoredFormRoundTrips() {
        FreshBoxLedger l = fresh();
        l.confirm("calibre");
        l.fail("kolibri");
        l.publish();
        FreshBoxLedger copy = new FreshBoxLedger(l.due(), l.confirmed(), l.failed(), l.mismatch(),
                l.failedStarts(), l.published());
        assertEquals(l.due(), copy.due());
        assertEquals(l.failedStarts(), copy.failedStarts());
        assertEquals(l.outcome().secure.notConfirmed, copy.outcome().secure.notConfirmed);
    }
}
