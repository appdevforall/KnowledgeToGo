/*
 * ============================================================================
 * Name        : BottomFadeScrollView.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-686. A ScrollView that can fade its bottom edge only.
 * ============================================================================
 */
package org.appdevforall.k2go.ui.notice;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ScrollView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/** The scroll area of a step screen. An {@link ActionNotice} fades its bottom edge as a "more below" cue. */
public class BottomFadeScrollView extends ScrollView {

    private final List<Runnable> scrollWatchers = new ArrayList<>();
    /** The notice that set the fade; only that one removes it (a screen can have a notice per page). */
    private Object fadeOwner;

    public BottomFadeScrollView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setSaveEnabled(false);   // a notice finds its place from the top; a restored scroll would hide it
    }

    void onScroll(Runnable watcher) { scrollWatchers.add(watcher); }

    /** Fades the last [length] px for [owner]; 0 removes the fade of that owner. */
    void setBottomFade(Object owner, int length) {
        if (length > 0) {
            fadeOwner = owner;
            setFadingEdgeLength(length);
        } else if (fadeOwner == owner) {
            fadeOwner = null;
        } else {
            return;
        }
        setVerticalFadingEdgeEnabled(fadeOwner != null);
        invalidate();
    }

    @Override protected float getTopFadingEdgeStrength() { return 0f; }

    @Override protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        super.onScrollChanged(l, t, oldl, oldt);
        if (scrollWatchers == null) return;   // called by the super constructor
        for (Runnable w : scrollWatchers) w.run();
    }
}
