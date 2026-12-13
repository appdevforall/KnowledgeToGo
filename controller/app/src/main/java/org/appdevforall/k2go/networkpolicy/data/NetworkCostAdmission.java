package org.appdevforall.k2go.networkpolicy.data;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.appdevforall.k2go.networkpolicy.domain.MeteredLink;
import org.appdevforall.k2go.networkpolicy.domain.NetworkPolicy;
import org.appdevforall.k2go.networkpolicy.domain.NetworkPolicyDecision;

/**
 * The one headless "may a heavy transfer start now, cost-wise?" decision (ADR-395).
 *
 * <p>It is the single source of the classify + consent + policy glue, used by both
 * the UI gate ({@code NetworkPolicyGate}, which needs the full decision to choose
 * dialog vs snackbar) and the content-stream admission ({@code ContentAdmission},
 * which needs only the boolean). Data-layer, so the system-side admission can call
 * it without depending on presentation.
 */
public final class NetworkCostAdmission {

    private NetworkCostAdmission() {}

    private static final NetworkPolicy POLICY = new NetworkPolicy();

    /**
     * K2GO-590: the decision plus, when the network is metered, its link kind, from ONE read of the
     * active default network. The UI gate names the metered link in its prompt, so the cost class and
     * the link must describe the same network -- they come from the same NetworkCapabilities (the race
     * {@link AndroidNetworkClassifier#read} already closes for the metered notice).
     */
    public static final class Admission {
        @NonNull public final NetworkPolicyDecision decision;
        /** The link kind of the metered network, for the prompt wording; null when not metered. */
        @Nullable public final MeteredLink link;

        Admission(@NonNull NetworkPolicyDecision decision, @Nullable MeteredLink link) {
            this.decision = decision;
            this.link = link;
        }
    }

    /** The decision and the metered link from one read (K2GO-590). */
    @NonNull
    public static Admission admitNow(@NonNull Context ctx) {
        AndroidNetworkClassifier.Reading reading = AndroidNetworkClassifier.read(ctx);
        NetworkPolicyDecision decision = POLICY.decideHeavyStart(
                reading.cls, SessionMeteredConsentStore.get().isGranted());
        return new Admission(decision, reading.link);
    }

    /** The full decision for the active default network and the current session consent. */
    @NonNull
    public static NetworkPolicyDecision decideNow(@NonNull Context ctx) {
        return admitNow(ctx).decision;
    }

    /**
     * True when a heavy transfer may start now on cost grounds (unmetered, or the
     * user consented this session). False means HOLD: leave the order banked, a
     * later pass takes it once the network is free or consent is given -- the same
     * "deferred is not a failure" contract the other admission checks use.
     */
    public static boolean allowsHeavyStartNow(@NonNull Context ctx) {
        return decideNow(ctx) == NetworkPolicyDecision.ALLOW;
    }

    /**
     * K2GO-580 / K2GO-588: may the app connect out on its own, with no user tap (an update check, a
     * live catalog read)? Only when the user chose to request online content (OnlineConsent) and the
     * network is unmetered. Session consent does not count here: it covers what the user asked for,
     * not traffic the user cannot see. A user tap goes through NetworkPolicyGate.
     */
    public static boolean allowsAutomatic(@NonNull Context ctx) {
        return org.appdevforall.k2go.delivery.data.OnlineConsent.isEnabled(ctx)
                && AndroidNetworkClassifier.classify(ctx)
                == org.appdevforall.k2go.networkpolicy.domain.NetworkClass.UNMETERED;
    }
}
