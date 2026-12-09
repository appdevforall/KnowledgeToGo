/*
 * ============================================================================
 * Name        : IdleWatcher.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. Registered once from IIABApplication. It keeps the time of the last user
 *               input on any screen of the app, and when the idle time is over it opens the
 *               screensaver on the screen in front. It is the one owner of "last input".
 *               "Which screen is in front" comes from ForegroundActivityHolder (no second copy).
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.presentation;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Window;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.appdevforall.k2go.screensaver.domain.IdlePolicy;
import org.appdevforall.k2go.screensaver.domain.ScreensaverSettings;
import org.appdevforall.k2go.ui.ForegroundActivityHolder;

public final class IdleWatcher implements Application.ActivityLifecycleCallbacks {

    private final ScreensaverSettings settings;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable check = this::check;
    // Main thread only: written on each input event, read by check().
    private long lastInputMs = SystemClock.uptimeMillis();
    private final Runnable markInput = () -> lastInputMs = SystemClock.uptimeMillis();

    public IdleWatcher(ScreensaverSettings settings) {
        this.settings = settings;
        // A new choice in Settings applies now, not at the next screen change.
        settings.setOnChangeListener(() -> schedule(0L));
    }

    @Override
    public void onActivityResumed(@NonNull Activity a) {
        if (a instanceof ScreensaverActivity) return;
        watch(a.getWindow());
        // A screen that comes to the front counts as input: the idle time starts here.
        markInput.run();
        schedule(timeoutMs());
    }

    /** Puts the wrapper on the window once; a resume after another wrapper was set adds it again. */
    private void watch(Window window) {
        Window.Callback cb = window.getCallback();
        if (cb == null || cb instanceof InputWatchingCallback) return;
        window.setCallback(new InputWatchingCallback(cb, markInput));
    }

    private long timeoutMs() {
        return IdlePolicy.effectiveTimeoutMs(settings.storedTimeoutMs());
    }

    private void schedule(long delayMs) {
        handler.removeCallbacks(check);
        handler.postDelayed(check, delayMs);
    }

    private void check() {
        long timeout = timeoutMs();
        long wait = IdlePolicy.msUntilDue(SystemClock.uptimeMillis(), lastInputMs, timeout);
        if (wait > 0) {
            schedule(wait);
            return;
        }
        Activity front = ForegroundActivityHolder.current();
        boolean blocked = front instanceof ScreensaverBlocker && ((ScreensaverBlocker) front).blocksScreensaver();
        switch (IdlePolicy.decide(settings.isEnabled(), front != null && !front.isFinishing(), blocked)) {
            case SHOW:
                front.startActivity(new Intent(front, ScreensaverActivity.class));
                front.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
                break;
            case RESTART_TIMER:
                markInput.run();
                schedule(timeout);
                break;
            case WAIT_FOR_NEXT_SCREEN:
                break;
        }
    }

    @Override public void onActivityCreated(@NonNull Activity a, @Nullable Bundle savedInstanceState) {}
    @Override public void onActivityStarted(@NonNull Activity a) {}
    @Override public void onActivityPaused(@NonNull Activity a) {}
    @Override public void onActivityStopped(@NonNull Activity a) {}
    @Override public void onActivitySaveInstanceState(@NonNull Activity a, @NonNull Bundle outState) {}
    @Override public void onActivityDestroyed(@NonNull Activity a) {}
}
