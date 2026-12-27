/*
 * ============================================================================
 * Name        : ListSheetHeight.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Height of the list sheets that open over a WebView
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.app.Activity;
import android.view.View;

/** Height of a bottom sheet with a scrolling list: a fraction of the screen, but always one full row. */
final class ListSheetHeight {
    private ListSheetHeight() { }

    /** {@code sheet} is complete, its list is still empty, and it is not on the screen yet. */
    static int measure(Activity activity, View sheet, float fraction, int rowPx) {
        android.util.DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        sheet.measure(View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        View content = activity.findViewById(android.R.id.content);
        int available = content != null && content.getHeight() > 0 ? content.getHeight() : dm.heightPixels;
        return of(Math.round(dm.heightPixels * fraction), sheet.getMeasuredHeight() + rowPx, available);
    }

    static int of(int wanted, int minimum, int available) {
        return Math.min(available, Math.max(wanted, minimum));
    }
}
