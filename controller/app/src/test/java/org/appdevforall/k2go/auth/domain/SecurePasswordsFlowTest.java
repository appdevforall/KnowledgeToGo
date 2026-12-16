package org.appdevforall.k2go.auth.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.annotation.NonNull;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** K2GO-658: the flow with a fake repository. The first test fails with the old behavior, which counted
 *  every ended call as a success. */
public class SecurePasswordsFlowTest {

    private static final int[] MIN = {1, 6, 9};

    /** answer: null = failure, TRUE = verified, FALSE = answered but not verified. */
    private static final class FakeRepo implements PasswordRepository {
        final Map<String, Boolean> answer = new HashMap<>();
        final List<String> calls = new ArrayList<>();

        @Override public void randomize(String service, Callback<RandomizeResult> cb) {
            calls.add(service);
            Boolean a = answer.get(service);
            if (a == null) cb.onFailure(Failure.FAILED);
            else cb.onResult(new RandomizeResult(a, a ? "pw" : null));
        }
        @Override public void status(String s, Callback<PasswordState> cb) { throw new UnsupportedOperationException(); }
        @Override public void reveal(String s, Callback<String> cb) { throw new UnsupportedOperationException(); }
        @Override public void change(String s, String p, Callback<Boolean> cb) { throw new UnsupportedOperationException(); }
        @Override public void reset(String s, Callback<Boolean> cb) { throw new UnsupportedOperationException(); }
        @Override public void repair(String s, String u, String p, Callback<Boolean> cb) { throw new UnsupportedOperationException(); }
    }

    private static final class Rec implements SecurePasswordsFlow.Listener {
        SecurePasswordsFlow.Finished finished;
        int finishedCount;
        int updatingCount;
        @Override public void onUpdating(@NonNull SecurePasswordsFlow.Origin o, @NonNull List<String> s) { updatingCount++; }
        @Override public void onFinished(SecurePasswordsFlow.Finished f) { finished = f; finishedCount++; }
    }

    @Test public void everyCallFailingIsNotAProtectedBox() {
        FakeRepo repo = new FakeRepo();   // every answer is a failure (a 404 on a box before 1.6.9)
        Rec rec = new Rec();
        new SecurePasswordsFlow(repo, rec, MIN).secureNow(SecurePasswordsFlow.Origin.RESOLVE, Arrays.asList("kolibri", "forgejo"));
        assertFalse(rec.finished.outcome.allConfirmed());
        assertEquals(Arrays.asList("kolibri", "forgejo"), rec.finished.outcome.notConfirmed);
    }

    @Test public void aFailureDoesNotStopTheRestAndIsNamed() {
        FakeRepo repo = new FakeRepo();
        repo.answer.put("kolibri", true);
        repo.answer.put("forgejo", true);   // "calibreweb" fails
        Rec rec = new Rec();
        new SecurePasswordsFlow(repo, rec, MIN).secureNow(SecurePasswordsFlow.Origin.RESOLVE,
                Arrays.asList("kolibri", "calibreweb", "forgejo"));
        assertEquals(Arrays.asList("kolibri", "calibreweb", "forgejo"), repo.calls);   // in order, one at a time
        assertEquals(Arrays.asList("kolibri", "forgejo"), rec.finished.outcome.confirmed);
        assertEquals(Arrays.asList("calibreweb"), rec.finished.outcome.notConfirmed);
    }

    @Test public void notVerifiedIsNotConfirmed() {
        FakeRepo repo = new FakeRepo();
        repo.answer.put("kolibri", false);
        Rec rec = new Rec();
        new SecurePasswordsFlow(repo, rec, MIN).secureNow(SecurePasswordsFlow.Origin.SCREEN, Arrays.asList("kolibri"));
        assertFalse(rec.finished.outcome.allConfirmed());
    }

    @Test public void updateDoneAndNewEnoughGoesOnOnce() {
        FakeRepo repo = new FakeRepo();
        repo.answer.put("kolibri", true);
        Rec rec = new Rec();
        SecurePasswordsFlow flow = new SecurePasswordsFlow(repo, rec, MIN);
        flow.updateStarted(SecurePasswordsFlow.Origin.RESOLVE, Arrays.asList("kolibri"));
        assertTrue(flow.isUpdating());
        flow.updateEnded(true, "1.6.9");
        assertFalse(flow.isUpdating());
        assertEquals(SecurePasswordsFlow.Kind.SECURED, rec.finished.kind);
        assertTrue(rec.finished.outcome.allConfirmed());
        flow.updateEnded(true, "1.6.9");   // a second end signal does nothing
        assertEquals(1, rec.finishedCount);
        assertEquals(1, repo.calls.size());
    }

    @Test public void updateDoneButStillOldDoesNotTryAndDoesNotLoop() {
        FakeRepo repo = new FakeRepo();
        Rec rec = new Rec();
        SecurePasswordsFlow flow = new SecurePasswordsFlow(repo, rec, MIN);
        flow.updateStarted(SecurePasswordsFlow.Origin.SCREEN, Arrays.asList("kolibri"));
        flow.updateEnded(true, "1.6.8");
        assertEquals(SecurePasswordsFlow.Kind.NOT_REACHED, rec.finished.kind);
        assertTrue(repo.calls.isEmpty());
        assertFalse(flow.isUpdating());
    }

    @Test public void errorOrCancelledMakesNoCall() {
        FakeRepo repo = new FakeRepo();
        Rec rec = new Rec();
        SecurePasswordsFlow flow = new SecurePasswordsFlow(repo, rec, MIN);
        flow.updateStarted(SecurePasswordsFlow.Origin.RESOLVE, Arrays.asList("kolibri"));
        flow.updateEnded(false, "1.6.9");
        assertNull(rec.finished);
        assertEquals(1, rec.finishedCount);
        assertTrue(repo.calls.isEmpty());
    }

    @Test public void aSecondRequestJoinsTheRunningUpdate() {
        FakeRepo repo = new FakeRepo();
        repo.answer.put("kolibri", true);
        repo.answer.put("forgejo", true);
        Rec rec = new Rec();
        SecurePasswordsFlow flow = new SecurePasswordsFlow(repo, rec, MIN);
        flow.updateStarted(SecurePasswordsFlow.Origin.RESOLVE, Arrays.asList("kolibri"));
        flow.updateStarted(SecurePasswordsFlow.Origin.SCREEN, Arrays.asList("kolibri", "forgejo"));
        flow.updateEnded(true, "1.7.0");
        assertNotNull(rec.finished);
        assertEquals(SecurePasswordsFlow.Origin.RESOLVE, rec.finished.origin);   // the first asker owns it
        assertEquals(Arrays.asList("kolibri", "forgejo"), repo.calls);
    }

    @Test public void endSignalWithNothingWaitingIsIgnored() {
        Rec rec = new Rec();
        new SecurePasswordsFlow(new FakeRepo(), rec, MIN).updateEnded(true, "1.6.9");
        assertEquals(0, rec.finishedCount);
    }
}
