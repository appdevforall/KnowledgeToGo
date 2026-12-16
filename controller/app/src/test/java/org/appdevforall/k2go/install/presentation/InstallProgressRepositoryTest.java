package org.appdevforall.k2go.install.presentation;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** K2GO-648: the chosen content is handed over one time for each install that ends well. */
public class InstallProgressRepositoryTest {

    private final InstallProgressRepository repo = InstallProgressRepository.get();

    @Test
    public void eachSuccessIsTakenOneTime() {
        InstallState first = InstallState.success().withSeq(101L);
        assertTrue(repo.takeSuccess(first));
        assertFalse(repo.takeSuccess(first));
        assertTrue(repo.takeSuccess(InstallState.success().withSeq(102L)));
    }

    @Test
    public void otherPhasesAreNotTaken() {
        assertFalse(repo.takeSuccess(InstallState.failed("x").withSeq(201L)));
        assertFalse(repo.takeSuccess(InstallState.cancelled().withSeq(202L)));
        assertFalse(repo.takeSuccess(InstallState.idle()));
    }
}
