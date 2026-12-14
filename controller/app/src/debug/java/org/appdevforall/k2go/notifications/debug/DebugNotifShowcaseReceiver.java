package org.appdevforall.k2go.notifications.debug;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import org.appdevforall.k2go.diskguard.DiskGuardShowcase;
import org.appdevforall.k2go.install.presentation.InstallNotifications;
import org.appdevforall.k2go.networkpolicy.domain.MeteredLink;
import org.appdevforall.k2go.networkpolicy.presentation.MeteredNoticeShowcase;

import java.util.Arrays;

/**
 * DEBUG-ONLY. K2GO-590 notification showcase: posts one app notification through the same code that
 * the app uses, so a reviewer can see its icon and text without the real event (a full disk, a
 * runaway log, a failed install, a switch to a metered network). Lives in src/debug, so it never
 * ships in release. It only posts the notice: it does not stop, reap, install or change any state.
 *
 * <pre>
 * adb shell am broadcast \
 *   -a org.appdevforall.k2go.DEBUG_NOTIF_SHOWCASE \
 *   -n org.appdevforall.k2go/org.appdevforall.k2go.notifications.debug.DebugNotifShowcaseReceiver \
 *   --es which storage
 * </pre>
 *
 * Values of {@code which}: {@code storage}, {@code firehose}, {@code install},
 * {@code metered_mobile}, {@code metered_wifi}, {@code metered_other}. The Watchdog notice is not
 * here: it is the notice of the running Watchdog service; start the server to see it.
 *
 * <p>Keep the action ({@code -a}): some phones (EMUI) drop an explicit broadcast that has no action.
 * On Android 13 and later the app must have the notification permission. Watch the result in
 * logcat: {@code adb logcat -s K2Go-NotifShowcase}.
 */
public final class DebugNotifShowcaseReceiver extends BroadcastReceiver {

    private static final String TAG = "K2Go-NotifShowcase";

    @Override
    public void onReceive(Context context, Intent intent) {
        Context ctx = context.getApplicationContext();
        String which = String.valueOf(intent.getStringExtra("which"));
        try {
            switch (which) {
                case "storage":
                    DiskGuardShowcase.post(ctx, false);
                    break;
                case "firehose":
                    DiskGuardShowcase.post(ctx, true);
                    break;
                case "install":
                    InstallNotifications.createChannel(ctx);
                    InstallNotifications.postModuleFailure(ctx, Arrays.asList("calibreweb", "maps"));
                    break;
                case "metered_mobile":
                    MeteredNoticeShowcase.post(ctx, MeteredLink.MOBILE_DATA);
                    break;
                case "metered_wifi":
                    MeteredNoticeShowcase.post(ctx, MeteredLink.WIFI);
                    break;
                case "metered_other":
                    MeteredNoticeShowcase.post(ctx, MeteredLink.OTHER);
                    break;
                default:
                    Log.w(TAG, "unknown which=" + which);
                    return;
            }
            Log.i(TAG, "posted " + which);
        } catch (RuntimeException e) {
            Log.w(TAG, "could not post " + which, e);
        }
    }
}
