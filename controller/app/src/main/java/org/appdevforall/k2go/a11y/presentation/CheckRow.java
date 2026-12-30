/*
 * ============================================================================
 * Name        : CheckRow.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-690. Tells a screen reader that a whole row is one check box.
 * ============================================================================
 */
package org.appdevforall.k2go.a11y.presentation;

import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.widget.CheckBox;

import androidx.annotation.NonNull;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

/**
 * A list row that a tap selects, with a check box that only shows the state. The row is the control:
 * TalkBack reads its texts as one check box, and does not stop on the box, which has no name.
 */
public final class CheckRow {

    private CheckRow() {}

    /** @param box the check box inside {@code row}: the one source of "checked" and "enabled" */
    public static void expose(@NonNull View row, @NonNull CheckBox box) {
        box.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.setFocusable(false);   // the row is the one stop, also for a keyboard
        box.setClickable(false);   // a touch goes to the row
        ViewCompat.setAccessibilityDelegate(row, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host,
                                                          @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(CheckBox.class.getName());
                info.setCheckable(true);
                info.setChecked(box.isChecked());
                info.setEnabled(box.isEnabled());
            }

            @Override
            public void onInitializeAccessibilityEvent(@NonNull View host, @NonNull AccessibilityEvent event) {
                super.onInitializeAccessibilityEvent(host, event);
                event.setChecked(box.isChecked());
            }
        });
        // Also a row that a tap cannot select (it does not fit, it is covered) is one stop.
        ViewCompat.setScreenReaderFocusable(row, true);
    }
}
