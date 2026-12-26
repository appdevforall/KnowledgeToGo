/*
 * ============================================================================
 * Name        : IIABApplication.java
 * Author      : IIAB Project
 * Copyright   : Copyright (c) 2026 IIAB Project
 * Description : Main Application class for IIAB
 * ============================================================================
 */

package org.appdevforall.k2go;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.conscrypt.Conscrypt;
import org.appdevforall.k2go.analytics.AnalyticsClient;

import java.security.Security;

import android.util.Log;

public class IIABApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        // K2GO-478: the saved light/dark choice, before any activity inflates.
        org.appdevforall.k2go.apptheme.data.AppThemeController.restore(this);
        // K2GO-693: a language stored as "no" by an older version becomes "nb", the code the app ships.
        org.appdevforall.k2go.applang.data.OldLanguageCodeMigration.install(this);
        // ADFA-4640: wire up persistence for the server log (survives app restarts).
        org.appdevforall.k2go.LogRepository.get().init(this);
        // K2GO-584 (privacy): a share log left by a process that died while sharing.
        org.appdevforall.k2go.RsyncManager.deleteDaemonLog(this);
        // K2GO-481: and its rsync password files (no share or copy runs before this point).
        org.appdevforall.k2go.RsyncManager.deleteSecrets(this);
        // K2GO-545: and its Wi-Fi Direct group, which the system keeps up without us.
        org.appdevforall.k2go.hotspot.data.LeftoverGroupCleaner.run(this);
        // ADFA-5343 (Phase 1): establish the app-scoped server-lifecycle reconciler.
        // ADFA-5343 (Phase 4a): start its own background tick so it can bring the box up / re-drive a flap
        // with NO foreground Activity. The tick stands down while an Activity is foregrounded (the Activity
        // poll + bridge drive then); it only actuates OFF-UI when backgrounded.
        org.appdevforall.k2go.env.ServerLifecycleReconciler.get().startBackgroundTick(this);
        // K2GO-395 (ADR-395): one process-scoped watcher of the default-network cost class.
        // Proactive alert on crossing into metered + clears the session metered-consent on leaving
        // metered. Reuses the existing NetworkStateLiveData callback (one source of the change fact).
        org.appdevforall.k2go.networkpolicy.presentation.MeteredNetworkObserver.start(this);
        // K2GO-671: random passwords that a fresh install left due (a process death cut the job) go on
        // at the next box start, with no screen.
        org.appdevforall.k2go.auth.data.FreshBoxPasswords.of(this).start();
        // We inject Conscrypt as the app's primary security provider
        try {
            Security.insertProviderAt(Conscrypt.newProvider(), 1);
            Log.i("IIABApplication", "Conscrypt initialized successfully.");
        } catch (Exception e) {
            Log.e("IIABApplication", "Error initializing Conscrypt", e);
        }

        // K2GO-588: no outbound request before the first app call goes out with a device-revealing
        // User-Agent; every HttpURLConnection without its own agent sends this neutral one.
        System.setProperty("http.agent", "K2Go");

        // K2GO-588: the one privacy choice replaces the two old opt-ins; their answers are dropped
        // and the user is asked again (OnlineChoiceDialog). Crash reports start here, before our
        // handler, so K2GoUncaughtExceptionHandler wraps Sentry: save -> report.
        org.appdevforall.k2go.delivery.data.OnlineConsent.dropOldAnswers(this);
        org.appdevforall.k2go.delivery.OnlineChoiceEffects.startCrashReports(this);

        // Capture uncaught exceptions into a crash report, offered on next launch.
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(
                new org.appdevforall.k2go.feedback.crash.K2GoUncaughtExceptionHandler(
                        this, new org.appdevforall.k2go.feedback.crash.data.CrashReportStore(this), previous));

        // Operational usage analytics (no-op unless the operator opted in). Emits first_run
        // once, plus app_opened + session duration as the process moves fore/background.
        AnalyticsClient.with(this).applyConsent();
        AnalyticsClient.with(this).logFirstRunIfNeeded();
        registerActivityLifecycleCallbacks(new ForegroundTracker());
        // K2GO-439: one owner pads every activity's content by the system-bar insets (targetSdk 35
        // edge-to-edge); screens that manage their own insets opt out via EdgeToEdge.SelfManaged.
        registerActivityLifecycleCallbacks(new org.appdevforall.k2go.ui.EdgeToEdgeCallbacks());
        // K2GO-557: one app-scoped holder of the foreground Activity. Exposes current() (a reusable
        // handle for app-wide work) and re-shows a pending dash-node update failure on the next resume.
        registerActivityLifecycleCallbacks(new org.appdevforall.k2go.ui.ForegroundActivityHolder());
        // Screensaver: after the idle time with no input on any screen, it covers the app in front.
        registerActivityLifecycleCallbacks(new org.appdevforall.k2go.screensaver.presentation.IdleWatcher(
                new org.appdevforall.k2go.screensaver.data.ScreensaverPrefs(this)));
    }

    /**
     * Tracks whole-process foreground state with a simple started-activity counter:
     * 0 -> 1 is an app open (session start), 1 -> 0 is the app going to the background
     * (session end + duration). Good enough for operational metrics without extra deps.
     */
    private final class ForegroundTracker implements ActivityLifecycleCallbacks {
        private int startedActivities = 0;
        private long sessionStartMs = 0L;

        @Override
        public void onActivityStarted(@NonNull Activity activity) {
            if (startedActivities == 0) {
                sessionStartMs = System.currentTimeMillis();
                AnalyticsClient.with(IIABApplication.this).logAppOpened();
            }
            startedActivities++;
        }

        @Override
        public void onActivityStopped(@NonNull Activity activity) {
            startedActivities--;
            if (startedActivities <= 0) {
                startedActivities = 0;
                if (sessionStartMs > 0L) {
                    AnalyticsClient.with(IIABApplication.this)
                            .logSession(System.currentTimeMillis() - sessionStartMs);
                    sessionStartMs = 0L;
                }
            }
        }

        @Override
        public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
        }

        @Override
        public void onActivityResumed(@NonNull Activity activity) {
        }

        @Override
        public void onActivityPaused(@NonNull Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
        }

        @Override
        public void onActivityDestroyed(@NonNull Activity activity) {
        }
    }
}
