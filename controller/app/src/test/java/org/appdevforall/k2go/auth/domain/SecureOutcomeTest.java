package org.appdevforall.k2go.auth.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** K2GO-658: "protected" only when something was confirmed and nothing is left unconfirmed. */
public class SecureOutcomeTest {
    @Test public void allConfirmed() {
        assertTrue(new SecureOutcome(Arrays.asList("kolibri", "forgejo"), Collections.<String>emptyList()).allConfirmed());
    }

    @Test public void oneNotConfirmedIsNotASuccess() {
        assertFalse(new SecureOutcome(Arrays.asList("kolibri"), Arrays.asList("forgejo")).allConfirmed());
    }

    @Test public void allFailedIsNotASuccess() {
        assertFalse(new SecureOutcome(Collections.<String>emptyList(), Arrays.asList("kolibri")).allConfirmed());
    }

    @Test public void emptyIsNotASuccess() {
        assertFalse(new SecureOutcome(Collections.<String>emptyList(), Collections.<String>emptyList()).allConfirmed());
    }

    @Test public void aServiceThatWasNeverAskedBlocksTheCard() {
        SecureOutcome o = new SecureOutcome(Arrays.asList("kolibri"), Collections.<String>emptyList())
                .withUnasked(Arrays.asList("calibreweb"));
        assertFalse(o.allConfirmed());
        assertEquals(Arrays.asList("calibreweb"), o.notConfirmed);
    }
}
