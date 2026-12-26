package org.appdevforall.k2go.bootgate.presentation;

import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.Log;

import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieProperty;
import com.airbnb.lottie.model.KeyPath;
import com.airbnb.lottie.value.LottieValueCallback;

import org.appdevforall.k2go.bootgate.domain.SignLabel;
import org.appdevforall.k2go.ui.text.FitToOneLine;

/**
 * Makes the translated words of the boot sign fit inside the board (K2GO-693).
 *
 * <p>The sign shows two words, one on each side of a flip. One size is used for both words: the size
 * at which the wider word fits. So the text size does not change during the animation. When both
 * words fit at the size of the animation, nothing changes. The size only goes down.
 */
public final class SignLabelSize {

    private static final String TAG = "SignLabelSize";

    private SignLabelSize() {}

    /**
     * Sets the label size of the boot sign. Call it one time, before the animation plays.
     *
     * @param gate the view that plays the boot animation
     * @param typeface the typeface that the sign draws with (the font delegate of the view)
     * @param words the words that the sign shows
     */
    public static void apply(LottieAnimationView gate, Typeface typeface, String... words) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(typeface);
        paint.setTextSize(SignLabel.DESIGN_SIZE);
        float widest = 0f;
        for (String word : words) {
            widest = Math.max(widest, width(paint, word));
        }
        float available = SignLabel.availableWidth();
        // No smallest size: a sign cannot go to two lines, so the word must fit.
        float size = FitToOneLine.size(SignLabel.DESIGN_SIZE, widest, available, 0f);
        Log.d(TAG, "widest=" + widest + " available=" + available + " size=" + size);
        if (size < SignLabel.DESIGN_SIZE) {
            gate.addValueCallback(new KeyPath(SignLabel.LAYER), LottieProperty.TEXT_SIZE,
                    new LottieValueCallback<>(size));
        }
    }

    /** The line width at the design size, measured one code point at a time like Lottie does. */
    private static float width(Paint paint, String word) {
        float glyphs = 0f;
        int characters = 0;
        for (int i = 0; i < word.length(); ) {
            int end = i + Character.charCount(word.codePointAt(i));
            glyphs += paint.measureText(word, i, end);
            characters++;
            i = end;
        }
        return SignLabel.lineWidth(glyphs, characters, SignLabel.DESIGN_SIZE);
    }
}
