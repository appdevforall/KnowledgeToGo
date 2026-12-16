package org.appdevforall.k2go.networkpolicy.presentation;

import android.app.Activity;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.delivery.data.OnlineConsent;
import org.appdevforall.k2go.networkpolicy.data.NetworkCostAdmission;
import org.appdevforall.k2go.networkpolicy.domain.MeteredLink;
import org.appdevforall.k2go.networkpolicy.domain.NetworkPolicyDecision;
import org.appdevforall.k2go.networkpolicy.data.SessionMeteredConsentStore;
import org.appdevforall.k2go.ui.dialog.BrandDialog;
import org.appdevforall.k2go.util.Snackbars;

/**
 * The user-facing PROMPT for a costed start (ADR-395). A commit point (a Download
 * button) wraps its start so the user is asked before spending metered data:
 *
 * <pre>NetworkPolicyGate.guardHeavyStart(activity, () -&gt; a.startZimDownload());</pre>
 *
 * <p>Stateless, like {@code OpReturnNavigator}: it owns no "is metered" flag. It
 * reads the decision from {@link NetworkCostAdmission} (the one classify + consent
 * + policy source) and either proceeds, asks, or reports offline.
 *
 * <p>For the banked content streams (ZIM/Books/Kolibri) the actual HOLD is enforced
 * headless in {@code ContentAdmission}; declining here just leaves the order queued,
 * so the two-arg form takes no decline action. A direct, non-banked start (FQR maps,
 * which is a user-driven Operation, not a banked ContentType, and so is NOT covered
 * by ContentAdmission) uses the three-arg form to undo its own UI on decline -- e.g.
 * clear the drawn map region -- since there is no queue to fall back on.
 */
public final class NetworkPolicyGate {

    private NetworkPolicyGate() {}

    /**
     * K2GO-588: a control that needs the internet looks grey while the app is kept offline, but it
     * stays enabled: a tap goes through the gate, which offers to allow it for this action only.
     */
    public static void markNeedsInternet(@Nullable View control) {
        markNeedsInternet(control, 1f);
    }

    /** The same, for a control whose own look sets {@code onlineAlpha} (for example 0.6 when idle). */
    public static void markNeedsInternet(@Nullable View control, float onlineAlpha) {
        if (control == null) return;
        control.setAlpha(OnlineConsent.isEnabled(control.getContext()) ? onlineAlpha : 0.5f);
    }

    /** Two-arg form: decline/offline is a no-op (the order stays banked and drains later). */
    public static void guardHeavyStart(@NonNull Activity activity, @NonNull Runnable onProceed) {
        guardHeavyStart(activity, onProceed, () -> {});
    }

    /**
     * Three-arg form: {@code onDeclined} runs when the user declines the metered
     * prompt (or dismisses it) or when there is no network -- for callers with no
     * queue, so they can undo the UI they were about to commit.
     */
    public static void guardHeavyStart(@NonNull Activity activity, @NonNull Runnable onProceed,
                                       @NonNull Runnable onDeclined) {
        guard(activity, onProceed, onDeclined, onDeclined, true);
    }

    /**
     * K2GO-588: for a caller that banks its order before the gate. {@code onKeptOffline} runs when
     * the user keeps the app offline, so the caller takes the order back: a banked order drains on a
     * later pass, and that pass must not connect for an order the user did not allow.
     */
    public static void guardOrder(@NonNull Activity activity, @NonNull Runnable onProceed,
                                  @NonNull Runnable onDeclined, @NonNull Runnable onKeptOffline) {
        guard(activity, onProceed, onDeclined, onKeptOffline, true);
    }

    /**
     * K2GO-580: the same prompt for one action only (a catalog refresh, an update check, a map size
     * estimate). "Continue" does NOT grant the session consent, so it never releases the banked
     * download queue onto mobile data.
     */
    public static void guardThisAction(@NonNull Activity activity, @NonNull Runnable onProceed,
                                       @NonNull Runnable onDeclined) {
        guard(activity, onProceed, onDeclined, onDeclined, false);
    }

    /** K2GO-658: the same prompt for one action only, with the texts of that action (an update that a
     *  feature needs first) in place of the generic ones. */
    public static void guardThisAction(@NonNull Activity activity, @NonNull Runnable onProceed,
                                       @NonNull Runnable onDeclined, @NonNull CharSequence offlineMsg,
                                       @NonNull CharSequence meteredMsg) {
        guard(activity, onProceed, onDeclined, onDeclined, false, offlineMsg, meteredMsg);
    }

    private static void guard(@NonNull Activity activity, @NonNull Runnable onProceed,
                              @NonNull Runnable onDeclined, @NonNull Runnable onKeptOffline,
                              boolean grantSession) {
        guard(activity, onProceed, onDeclined, onKeptOffline, grantSession, null, null);
    }

    private static void guard(@NonNull Activity activity, @NonNull Runnable onProceed,
                              @NonNull Runnable onDeclined, @NonNull Runnable onKeptOffline,
                              boolean grantSession, @Nullable CharSequence offlineMsg,
                              @Nullable CharSequence meteredMsg) {
        NetworkCostAdmission.Admission admission = NetworkCostAdmission.admitNow(activity);
        boolean online = OnlineConsent.isEnabled(activity);
        // K2GO-588: with Keep offline, the user allows the internet for this one action only. Nothing
        // is stored, so the next action asks again. No network: the offline snackbar is enough, and
        // nothing is banked, since a later drain would connect for an order nobody allowed.
        if (admission.decision != NetworkPolicyDecision.BLOCKED_NO_NETWORK && !online) {
            new BrandDialog(activity)
                    .setTitle(R.string.k2go_offline_action_title)
                    .setMessage(offlineMsg != null ? offlineMsg : activity.getString(R.string.k2go_offline_action_msg))
                    .setPositive(R.string.analytics_enroll_decline, onKeptOffline::run)
                    .setNegative(R.string.k2go_offline_action_allow_once,
                            () -> decide(activity, NetworkCostAdmission.admitNow(activity),
                                    onProceed, onKeptOffline, grantSession, meteredMsg))
                    .setOnCancel(onKeptOffline::run)
                    .show();
            return;
        }
        decide(activity, admission, onProceed, online ? onDeclined : onKeptOffline, grantSession, meteredMsg);
    }

    /** K2GO-590: the metered prompt names the link only when the phone knows it, the same way the
     *  metered notice does ({@code MeteredNetworkObserver.titleRes}). A metered Wi-Fi is usually the
     *  hotspot of another phone, but it can also be a Wi-Fi that the user marked as metered, so the
     *  prompt never falsely claims "mobile data" on a metered Wi-Fi. */
    private static int titleRes(@Nullable MeteredLink link) {
        if (link == null) return R.string.k2go_netpolicy_metered_title_other;
        switch (link) {
            case MOBILE_DATA: return R.string.k2go_netpolicy_metered_title;
            case WIFI: return R.string.k2go_netpolicy_metered_title_wifi;
            default: return R.string.k2go_netpolicy_metered_title_other;
        }
    }

    private static void decide(@NonNull Activity activity, @NonNull NetworkCostAdmission.Admission admission,
                               @NonNull Runnable onProceed, @NonNull Runnable onDeclined,
                               boolean grantSession, @Nullable CharSequence meteredMsg) {
        switch (admission.decision) {
            case ALLOW:
                onProceed.run();
                return;
            case NEEDS_CONSENT:
                new BrandDialog(activity)
                        .setTitle(titleRes(admission.link))
                        .setMessage(meteredMsg != null ? meteredMsg : activity.getString(R.string.k2go_netpolicy_metered_msg))
                        .setPositive(R.string.k2go_netpolicy_continue, () -> {
                            if (grantSession) SessionMeteredConsentStore.get().grant();
                            onProceed.run();
                        })
                        .setNegative(R.string.k2go_netpolicy_not_now, onDeclined::run)
                        .setOnCancel(onDeclined::run)
                        .show();
                return;
            case BLOCKED_NO_NETWORK:
            default:
                View root = activity.findViewById(android.R.id.content);
                if (root != null) {
                    Snackbars.make(root, R.string.k2go_netpolicy_offline).show();
                }
                onDeclined.run();
        }
    }
}
