/*
 * ============================================================================
 * Name        : InputWatchingCallback.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. Wraps the Window.Callback of an Activity: it tells the idle watcher about
 *               each touch, key and motion event, and passes every call on unchanged. One wrapper
 *               covers all screens, so no screen needs its own onUserInteraction code.
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.presentation;

import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.List;

final class InputWatchingCallback implements Window.Callback {

    private final Window.Callback inner;
    private final Runnable onInput;

    InputWatchingCallback(Window.Callback inner, Runnable onInput) {
        this.inner = inner;
        this.onInput = onInput;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        onInput.run();
        return inner.dispatchTouchEvent(event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        onInput.run();
        return inner.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        onInput.run();
        return inner.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchTrackballEvent(MotionEvent event) {
        onInput.run();
        return inner.dispatchTrackballEvent(event);
    }

    @Override public boolean dispatchKeyShortcutEvent(KeyEvent event) { return inner.dispatchKeyShortcutEvent(event); }
    @Override public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) { return inner.dispatchPopulateAccessibilityEvent(event); }
    @Nullable @Override public View onCreatePanelView(int featureId) { return inner.onCreatePanelView(featureId); }
    @Override public boolean onCreatePanelMenu(int featureId, Menu menu) { return inner.onCreatePanelMenu(featureId, menu); }
    @Override public boolean onPreparePanel(int featureId, @Nullable View view, Menu menu) { return inner.onPreparePanel(featureId, view, menu); }
    @Override public boolean onMenuOpened(int featureId, Menu menu) { return inner.onMenuOpened(featureId, menu); }
    @Override public boolean onMenuItemSelected(int featureId, MenuItem item) { return inner.onMenuItemSelected(featureId, item); }
    @Override public void onWindowAttributesChanged(WindowManager.LayoutParams attrs) { inner.onWindowAttributesChanged(attrs); }
    @Override public void onContentChanged() { inner.onContentChanged(); }
    @Override public void onWindowFocusChanged(boolean hasFocus) { inner.onWindowFocusChanged(hasFocus); }
    @Override public void onAttachedToWindow() { inner.onAttachedToWindow(); }
    @Override public void onDetachedFromWindow() { inner.onDetachedFromWindow(); }
    @Override public void onPanelClosed(int featureId, Menu menu) { inner.onPanelClosed(featureId, menu); }
    @Override public boolean onSearchRequested() { return inner.onSearchRequested(); }
    @Override public boolean onSearchRequested(SearchEvent searchEvent) { return inner.onSearchRequested(searchEvent); }
    @Nullable @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) { return inner.onWindowStartingActionMode(callback); }
    @Nullable @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) { return inner.onWindowStartingActionMode(callback, type); }
    @Override public void onActionModeStarted(ActionMode mode) { inner.onActionModeStarted(mode); }
    @Override public void onActionModeFinished(ActionMode mode) { inner.onActionModeFinished(mode); }

    @Override
    public void onProvideKeyboardShortcuts(List<KeyboardShortcutGroup> data, @Nullable Menu menu, int deviceId) {
        inner.onProvideKeyboardShortcuts(data, menu, deviceId);
    }

    @RequiresApi(26)
    @Override
    public void onPointerCaptureChanged(boolean hasCapture) {
        inner.onPointerCaptureChanged(hasCapture);
    }
}
