/*
 * ============================================================================
 * Name        : ScreensaverActivity.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. A black full-screen window over the app, with low brightness for this
 *               window only (no system setting changes) and the lowest refresh rate of the panel.
 *               A touch or a key closes it, and the screen below is ready at once: it never locks the
 *               phone. On a charger it keeps the screen on; on battery the system timeout still applies.
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.presentation;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Display;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.WindowManager;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.appdevforall.k2go.ui.EdgeToEdge;
import org.appdevforall.k2go.ui.ForegroundActivityHolder;

public final class ScreensaverActivity extends AppCompatActivity
        implements EdgeToEdge.SelfManaged, ForegroundActivityHolder.DialogExempt {

    /** Window brightness, 0 to 1. Not 0: on some phones 0 turns the backlight off. */
    static final float SCREEN_BRIGHTNESS = 0.03f;

    private final BroadcastReceiver powerReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent battery) {
            keepScreenOnWhilePlugged(battery);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(new TraceView(this));
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = SCREEN_BRIGHTNESS;
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        int mode = lowestRefreshMode();
        if (mode != 0) lp.preferredDisplayModeId = mode;
        getWindow().setAttributes(lp);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        hideSystemBars();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    /** The status and navigation bars are the most static pixels of a phone: hide them here. */
    private void hideSystemBars() {
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsetsCompat.Type.systemBars());
    }

    /** The mode with the lowest refresh rate at the current resolution, or 0 to keep the current one. */
    private int lowestRefreshMode() {
        Display display = Build.VERSION.SDK_INT >= 30 ? getDisplay() : legacyDisplay();
        if (display == null) return 0;
        Display.Mode current = display.getMode();
        Display.Mode best = current;
        for (Display.Mode m : display.getSupportedModes()) {
            if (m.getPhysicalWidth() == current.getPhysicalWidth()
                    && m.getPhysicalHeight() == current.getPhysicalHeight()
                    && m.getRefreshRate() < best.getRefreshRate()) {
                best = m;
            }
        }
        return best == current ? 0 : best.getModeId();
    }

    @SuppressWarnings("deprecation")
    private Display legacyDisplay() {
        return getWindowManager().getDefaultDisplay();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        // The touch that closes the screensaver does not reach the screen below.
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) close();
        return true;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        // With TalkBack on, a tap arrives as a hover (touch exploration), not as a touch.
        if (ev.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER) close();
        return true;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) close();
        return true;
    }

    @Override
    protected void onStart() {
        super.onStart();
        // The battery broadcast is sticky: registration returns the current plug state at once.
        keepScreenOnWhilePlugged(ContextCompat.registerReceiver(this, powerReceiver,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED));
    }

    /**
     * A phone that serves the library is on a charger: there the screensaver keeps the screen on, so the
     * system timeout does not turn it off. On battery the system timeout still applies, so the battery
     * does not run down. The power button always turns the screen off.
     */
    private void keepScreenOnWhilePlugged(Intent battery) {
        boolean plugged = battery != null && battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        if (plugged) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        unregisterReceiver(powerReceiver);
        // The user left (Home, screen off, another app): do not keep a stale screensaver to come back to.
        if (!isFinishing()) finish();
    }

    private void close() {
        if (isFinishing()) return;
        finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }
}
