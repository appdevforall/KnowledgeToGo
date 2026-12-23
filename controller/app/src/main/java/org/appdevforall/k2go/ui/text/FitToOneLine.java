package org.appdevforall.k2go.ui.text;

import android.graphics.Paint;
import android.util.TypedValue;
import android.widget.TextView;

/**
 * K2GO-606: makes the text of a full-width view smaller, down to a limit, so that it stays on one line.
 *
 * <p>A label with the full app name ("Turn off Knowledge to Go") is longer in some languages than the
 * width of a small phone. The text gets smaller only when it does not fit; other languages keep the
 * normal size. When the text does not fit at the smallest size either, it keeps the normal size and
 * goes to a second line: it is never cut.
 */
public final class FitToOneLine {

    /** The smallest text size, as a part of the normal size. */
    public static final float MIN_RATIO = 0.75f;

    /** Pixels kept free, because the measured width and the drawn width can be different by a pixel. */
    private static final float SLACK_PX = 2f;

    private FitToOneLine() {}

    /**
     * Returns the text size that makes the text fit in the available width.
     *
     * @param normalPx the normal text size
     * @param widthAtNormalPx the text width at the normal size
     * @param availablePx the width for the text; 0 or less when the view has no size yet
     * @param minRatio the smallest size, as a part of the normal size
     */
    public static float size(float normalPx, float widthAtNormalPx, float availablePx, float minRatio) {
        if (availablePx <= 0f || widthAtNormalPx <= availablePx) {
            return normalPx;
        }
        float fit = normalPx * availablePx / widthAtNormalPx;
        // When the smallest size does not fit either, two lines at the normal size are easier to read
        // than two lines of small text.
        return fit < normalPx * minRatio ? normalPx : fit;
    }

    /** Keeps the text of the view on one line when its width changes or its text changes. */
    public static void apply(TextView view) {
        final float normalPx = view.getTextSize();
        view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            Paint paint = new Paint(view.getPaint());
            paint.setTextSize(normalPx);
            float width = paint.measureText(view.getText().toString());
            float available = view.getWidth() - view.getTotalPaddingLeft() - view.getTotalPaddingRight() - SLACK_PX;
            float target = size(normalPx, width, available, MIN_RATIO);
            if (Math.abs(view.getTextSize() - target) > 0.5f) {
                view.setTextSize(TypedValue.COMPLEX_UNIT_PX, target);
                // A layout request during a layout can be lost: the view keeps the height of two lines.
                view.post(view::requestLayout);
            }
        });
    }
}
