/*
 * ============================================================================
 * Name        : Fold.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-690. Tells a screen reader that a control opens and closes a part of the screen.
 * ============================================================================
 */
package org.appdevforall.k2go.a11y.presentation;

import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat;

import java.util.function.BooleanSupplier;

/**
 * The standard expand and collapse actions on the control of a fold. TalkBack reads "expanded" or
 * "collapsed" from them, in the language of the user, so no string is necessary.
 */
public final class Fold {

    private Fold() {}

    /** @param open reads the present state from its owner; the action does the click of the control */
    public static void expose(@NonNull View control, @NonNull BooleanSupplier open) {
        ViewCompat.setAccessibilityDelegate(control, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host,
                                                          @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(open.getAsBoolean()
                        ? AccessibilityActionCompat.ACTION_COLLAPSE : AccessibilityActionCompat.ACTION_EXPAND);
            }

            @Override
            public boolean performAccessibilityAction(@NonNull View host, int action, Bundle args) {
                if (action == (open.getAsBoolean() ? AccessibilityNodeInfoCompat.ACTION_COLLAPSE
                        : AccessibilityNodeInfoCompat.ACTION_EXPAND)) {
                    return host.performClick();
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
    }
}
