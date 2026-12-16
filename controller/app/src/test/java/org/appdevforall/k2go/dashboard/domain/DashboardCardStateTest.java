package org.appdevforall.k2go.dashboard.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.appdevforall.k2go.dashboard.domain.DashboardCardState.Kind;
import org.junit.Test;

/** Pure-JVM tests for the Dashboard card's update-affordance rule (ADFA-5339). */
public class DashboardCardStateTest {

    @Test public void offlineOverridesEverythingAndOffersNoUpdate() {
        // Even with a cached "update available", offline shows No connection — a rebuild can't fetch.
        DashboardCardState s = DashboardCardState.resolve(
                false, false, false, false, false, "1.2.7", null, true, true);
        assertEquals(Kind.OFFLINE, s.kind());
        assertTrue(s.isOffline());
        assertFalse(s.primaryIsUpdate());
        assertFalse("no version arrow while offline", s.showsVersionArrow());
    }

    @Test public void liveUpdateAvailableIsUpdateWithTheArrow() {
        DashboardCardState s = DashboardCardState.resolve(
                false, true, false, true, true, "1.2.7", "1.3.0", false, false);
        assertEquals(Kind.UPDATE_AVAILABLE, s.kind());
        assertTrue(s.primaryIsUpdate());
        assertTrue(s.showsVersionArrow());
        assertEquals("1.3.0", s.targetVersion());
        assertEquals("1.2.7", s.installedVersion());
    }

    @Test public void liveUpToDateIsRebuildNoArrow() {
        DashboardCardState s = DashboardCardState.resolve(
                false, true, false, true, false, "1.3.0", "1.3.0", false, false);
        assertEquals(Kind.UP_TO_DATE, s.kind());
        assertFalse(s.primaryIsUpdate());
        assertFalse(s.showsVersionArrow());
        assertNull(s.targetVersion());
    }

    @Test public void onlineButCheckFailedFallsBackToCache() {
        DashboardCardState up = DashboardCardState.resolve(
                false, true, false, false, false, "1.2.7", null, true, true);
        assertEquals(Kind.UPDATE_AVAILABLE, up.kind());
        // The cache holds only the boolean, so a cached update has no target version to arrow to.
        assertFalse("cached update has no target version", up.showsVersionArrow());
        assertNull(up.targetVersion());

        DashboardCardState latest = DashboardCardState.resolve(
                false, true, false, false, false, "1.3.0", null, true, false);
        assertEquals(Kind.UP_TO_DATE, latest.kind());
    }

    @Test public void onlineNoResultNoCacheIsChecking() {
        DashboardCardState s = DashboardCardState.resolve(
                false, true, true, false, false, null, null, false, false);
        assertEquals(Kind.CHECKING, s.kind());
        assertFalse(s.primaryIsUpdate());
        assertFalse(s.isOffline());
    }

    @Test public void sameVersionNeverArrows() {
        // A malformed "update available" whose target equals installed must not draw "v1.3.0 → v1.3.0".
        DashboardCardState s = DashboardCardState.resolve(
                false, true, false, true, true, "1.3.0", "1.3.0", false, false);
        assertEquals(Kind.UPDATE_AVAILABLE, s.kind());
        assertFalse(s.showsVersionArrow());
    }

    @Test public void missingVersionsDoNotArrow() {
        DashboardCardState s = DashboardCardState.resolve(
                false, true, false, true, true, "", "1.3.0", false, false);
        assertTrue(s.primaryIsUpdate());
        assertFalse("no installed version -> no arrow", s.showsVersionArrow());
    }

    // K2GO-658: Keep offline wins over every other state. Args: keptOffline, online, checkRuns, liveOk, liveUpdate,
    // installed, available, hasCache, cachedUpdate.

    @Test public void keptOfflineWithNoResultIsNotChecking() {
        DashboardCardState s = DashboardCardState.resolve(true, true, false, false, false, null, null, false, false);
        assertEquals(Kind.KEPT_OFFLINE, s.kind());
        assertFalse(s.primaryIsUpdate());
    }

    @Test public void keptOfflineWithNoNetworkIsStillKeptOffline() {
        DashboardCardState s = DashboardCardState.resolve(true, false, false, false, false, null, null, true, true);
        assertEquals(Kind.KEPT_OFFLINE, s.kind());
        assertFalse(s.isOffline());
        assertFalse("no network: no Update action", s.primaryIsUpdate());
    }

    @Test public void keptOfflineKeepsTheUpdateButtonFromTheSavedResultWithoutTheArrow() {
        DashboardCardState s = DashboardCardState.resolve(true, true, false, false, false, "1.6.8", null, true, true);
        assertEquals(Kind.KEPT_OFFLINE, s.kind());
        assertTrue(s.primaryIsUpdate());
        assertFalse(s.showsVersionArrow());
    }

    @Test public void keptOfflineWithASavedUpToDateResultOffersRebuild() {
        DashboardCardState s = DashboardCardState.resolve(true, true, false, false, false, null, null, true, false);
        assertEquals(Kind.KEPT_OFFLINE, s.kind());
        assertFalse(s.primaryIsUpdate());
    }

    @Test public void keptOfflineTurnedOnDuringACheckKeepsTheLiveFactAndTheState() {
        DashboardCardState s = DashboardCardState.resolve(true, true, false, true, true, "1.6.8", "1.6.9", true, true);
        assertEquals(Kind.KEPT_OFFLINE, s.kind());
        assertTrue(s.primaryIsUpdate());
        assertFalse(s.showsVersionArrow());
    }

    @Test public void noResultAndNoCheckIsNotCheckedAndNotAnEndlessChecking() {
        DashboardCardState s = DashboardCardState.resolve(false, true, false, false, false, null, null, false, false);
        assertEquals(Kind.NOT_CHECKED, s.kind());
        assertFalse(s.primaryIsUpdate());
    }

    // stillHolds args: keptOfflineNow, onlineNow, checkAllowedNow.
    @Test public void aStateHoldsOnlyForTheChoiceAndTheNetworkItWasMadeFor() {
        DashboardCardState kept = DashboardCardState.resolve(true, true, false, false, false, null, null, true, true);
        assertTrue(kept.stillHolds(true, true, false));
        assertFalse("the button depends on the network", kept.stillHolds(true, false, false));
        assertFalse("the user accepted online content", kept.stillHolds(false, true, true));
        DashboardCardState offline = DashboardCardState.resolve(false, false, false, false, false, null, null, false, false);
        assertTrue(offline.stillHolds(false, false, false));
        assertFalse("the network is back", offline.stillHolds(false, true, true));
        DashboardCardState live = DashboardCardState.resolve(false, true, false, true, true, "1.6.8", "1.6.9", true, true);
        assertTrue("a live result stays, with its arrow", live.stillHolds(false, true, true));
        assertFalse(live.stillHolds(false, false, false));
        assertFalse(live.stillHolds(true, true, false));
    }

    @Test public void aSavedResultAsksAgainOnlyWhenACheckIsAllowedAndNoneRuns() {
        DashboardCardState onMobileData = DashboardCardState.resolve(false, true, false, false, false, null, null, true, false);
        assertTrue("still on mobile data: nothing to ask", onMobileData.stillHolds(false, true, false));
        assertFalse("now on Wi-Fi", onMobileData.stillHolds(false, true, true));
        DashboardCardState checking = DashboardCardState.resolve(false, true, true, false, false, null, null, true, false);
        assertTrue("its check is on its way: no second one", checking.stillHolds(false, true, true));
        DashboardCardState none = DashboardCardState.resolve(false, true, false, false, false, null, null, false, false);
        assertFalse(none.stillHolds(false, true, true));
    }
}
