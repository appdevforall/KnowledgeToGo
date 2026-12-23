package org.appdevforall.k2go.forgejo.domain;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class RepoOfferTest {

    @Test
    public void noAnswerIsNeverARefusedPassword() {
        assertEquals(RepoOffer.NO_ANSWER, RepoOffer.of(false, false, 0));
        assertEquals(RepoOffer.NO_ANSWER, RepoOffer.of(false, true, 3));
    }

    @Test
    public void refusedPasswordBlocks() {
        assertEquals(RepoOffer.BLOCKED, RepoOffer.of(true, false, 0));
        assertEquals(RepoOffer.BLOCKED, RepoOffer.of(true, false, 3));
    }

    @Test
    public void theReposDecideBetweenInstallAndUpdate() {
        assertEquals(RepoOffer.INSTALL, RepoOffer.of(true, true, 0));
        assertEquals(RepoOffer.UPDATE, RepoOffer.of(true, true, 3));
    }
}
