/*
 * ============================================================================
 * Name        : ListSheet.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Bottom sheet with a scrolling list that opens over a WebView
 * ============================================================================
 */
package org.appdevforall.k2go.redesign;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/**
 * Its height is a fraction of the screen, more when the first row does not fit, never more than the space
 * that the bars and the keyboard leave. Each layout pass sets it, so it follows a rotation and the font size.
 */
final class ListSheet extends LinearLayout {
    private final float fraction;
    private final int minRow;
    final LinearLayout list;
    private final ScrollView scroll;

    /** {@code minRow} keeps the place of a row while the list loads or has no match. */
    ListSheet(Context context, float fraction, int minRow) {
        super(context);
        this.fraction = fraction;
        this.minRow = minRow;
        setOrientation(VERTICAL);
        list = new LinearLayout(context);
        list.setOrientation(VERTICAL);
        scroll = new ScrollView(context);
        scroll.addView(list);
    }

    /** The list takes the height that the other parts of the sheet leave. */
    void addList(int topMargin) {
        LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = topMargin;
        addView(scroll, lp);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        // With no height limit the list gets its full height: what is left is the fixed part.
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int fixed = getMeasuredHeight() - scroll.getMeasuredHeight();
        View first = list.getChildAt(0);
        int wanted = Math.round(getResources().getDisplayMetrics().heightPixels * fraction);
        int row = Math.max(minRow, first == null ? 0 : first.getMeasuredHeight());
        int height = height(wanted, fixed + row, MeasureSpec.getSize(heightSpec));
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }

    static int height(int wanted, int minimum, int available) {
        return Math.min(available, Math.max(wanted, minimum));
    }
}
