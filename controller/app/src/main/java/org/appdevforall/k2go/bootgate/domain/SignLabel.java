package org.appdevforall.k2go.bootgate.domain;

/**
 * The OPEN / CLOSED sign of the boot animation ({@code res/raw/library_animation.json}), in units
 * of the animation (its 1080 x 1920 frame). The values come from the animation file:
 * {@code SignLabelTest} reads the file and fails when they do not agree.
 *
 * <p>Lottie draws the label as one line with no box, centred on the board. A translated word that is
 * wider than the board goes outside it (K2GO-693: Serbian Cyrillic, German).
 */
public final class SignLabel {

    /** The name of the text layer in the animation. */
    public static final String LAYER = "SIGN_LABEL";

    /** The text size that the animation sets for the label. */
    public static final float DESIGN_SIZE = 44f;

    /** The tracking value ("tr") of the label text. */
    static final float TRACKING = 8f;

    /** The width of the board shape ("SIGN_BOARD"), from edge to edge of its outline. */
    static final float BOARD_WIDTH = 238.73685f;

    /** The width of the board outline. Half of it is inside the board. */
    static final float BOARD_STROKE = 8.526316f;

    /** The free space between the text and the inside edge of the outline, on each side. */
    static final float MARGIN = 12f;

    private SignLabel() {}

    /** The width that the label can use inside the board. */
    public static float availableWidth() {
        return BOARD_WIDTH - BOARD_STROKE - 2f * MARGIN;
    }

    /**
     * The width of one line of the label, as Lottie measures it: each character, then the tracking
     * after each character.
     *
     * @param glyphWidths the sum of the widths of the characters at {@code size}
     * @param characters the number of characters (code points)
     * @param size the text size
     */
    public static float lineWidth(float glyphWidths, int characters, float size) {
        return glyphWidths + characters * trackingAt(size);
    }

    /** The space that Lottie adds after each character at this text size. */
    static float trackingAt(float size) {
        return TRACKING / 10f * size / 100f;
    }
}
