package org.appdevforall.k2go.networkpolicy.presentation;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.networkpolicy.data.AndroidNetworkClassifier;
import org.appdevforall.k2go.networkpolicy.data.SessionMeteredConsentStore;
import org.appdevforall.k2go.networkpolicy.domain.MeteredLink;
import org.appdevforall.k2go.networkpolicy.domain.NetworkClass;
import org.appdevforall.k2go.networkpolicy.domain.NetworkTransition;
import org.appdevforall.k2go.sync.transport.NetworkStateLiveData;

/**
 * Process-wide watcher of the default-network cost class. Started once from
 * IIABApplication, mirroring {@code ServerLifecycleReconciler} (one process-scoped
 * owner). It REUSES the single existing default-network callback
 * ({@link NetworkStateLiveData}) instead of registering a second one -- one
 * source for the "network changed" fact (ADR-395).
 *
 * <p>Two jobs:
 * <ul>
 *   <li>Proactive alert: when the network crosses into metered, post a
 *       notification so the user knows further activity spends data -- even with
 *       no download pending.</li>
 *   <li>Consent lifecycle: clear the session metered-consent the moment the
 *       network leaves metered, so the next metered episode asks again (no stuck
 *       grant -- ADR-395).</li>
 * </ul>
 */
public final class MeteredNetworkObserver {

    private static final String CHANNEL_ID = "network_cost";
    private static final int NOTIF_ID = org.appdevforall.k2go.notifications.NotificationIds.NETWORK_COST; // stable id: re-alert replaces, never stacks

    private MeteredNetworkObserver() {}

    private static NetworkClass last = null;
    private static MeteredLink lastLink = null;   // K2GO-590: null when the network is not metered
    private static boolean started = false;

    /** Idempotent; call once from Application.onCreate on the main thread. */
    public static void start(@NonNull Application app) {
        if (started) return;   // guard: a second call must not add a second observeForever
        started = true;
        ensureChannel(app);
        AndroidNetworkClassifier.Reading now = AndroidNetworkClassifier.read(app);
        last = now.cls;
        lastLink = now.link;
        // K2GO-580: a notice left by a process the system killed is stale once we start on a network
        // that is not metered.
        if (last != NetworkClass.METERED) clearNotice(app);
        // observeForever keeps NetworkStateLiveData active for the process lifetime,
        // which is exactly the scope we want; no separate registration.
        NetworkStateLiveData.get(app).observeForever(token -> onNetworkChanged(app));
    }

    private static void onNetworkChanged(@NonNull Application app) {
        NetworkClass previous = last;
        MeteredLink previousLink = lastLink;
        AndroidNetworkClassifier.Reading now = AndroidNetworkClassifier.read(app);
        NetworkClass next = now.cls;
        MeteredLink nextLink = now.link;
        if (next == previous && nextLink == previousLink) return;
        last = next;
        lastLink = nextLink;
        if (next != NetworkClass.METERED) {
            SessionMeteredConsentStore.get().clear();
            clearNotice(app);   // K2GO-580: the notice is true only while the network is metered
        }
        if (NetworkTransition.shouldWarn(previous, previousLink, next, nextLink)) {
            notifyMetered(app, nextLink);
        }
    }

    /** K2GO-590: the title names the link only when the phone knows it (a metered Wi-Fi is usually
     *  the hotspot of another phone, but it can also be a Wi-Fi that the user marked as metered). */
    private static int titleRes(@NonNull MeteredLink link) {
        switch (link) {
            case MOBILE_DATA: return R.string.k2go_netpolicy_switched_title;
            case WIFI: return R.string.k2go_netpolicy_switched_title_wifi;
            default: return R.string.k2go_netpolicy_switched_title_other;
        }
    }

    /** Removes the metered network notice (K2GO-580): off a metered network, at start, and when K2Go turns off. */
    public static void clearNotice(@NonNull Context ctx) {
        NotificationManagerCompat.from(ctx).cancel(NOTIF_ID);
    }

    /** Package-private: the debug showcase posts the same notice. */
    static void notifyMetered(@NonNull Context ctx, @NonNull MeteredLink link) {
        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_warning)
                .setContentTitle(ctx.getString(titleRes(link)))
                .setContentText(ctx.getString(R.string.k2go_netpolicy_switched_msg))
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText(ctx.getString(R.string.k2go_netpolicy_switched_msg)))
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT);
        try {
            NotificationManagerCompat.from(ctx).notify(NOTIF_ID, b.build());
        } catch (SecurityException ignored) {
            // POST_NOTIFICATIONS not granted (Android 13+): the start-gate still protects cost.
        }
    }

    private static void ensureChannel(@NonNull Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    ctx.getString(R.string.k2go_netpolicy_channel),
                    NotificationManager.IMPORTANCE_DEFAULT);
            NotificationManager m = ctx.getSystemService(NotificationManager.class);
            if (m != null) m.createNotificationChannel(ch);
        }
    }
}
