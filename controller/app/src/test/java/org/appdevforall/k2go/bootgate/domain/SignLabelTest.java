package org.appdevforall.k2go.bootgate.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.appdevforall.k2go.ui.text.FitToOneLine;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class SignLabelTest {

    private static final float EPS = 0.001f;

    @Test
    public void availableWidthIsTheInsideOfTheBoardLessTheMargins() {
        assertEquals(238.73685f - 8.526316f - 24f, SignLabel.availableWidth(), EPS);
    }

    @Test
    public void trackingGrowsWithTheTextSize() {
        // "tr" 8 at size 44: 0.8 * 44 / 100.
        assertEquals(0.352f, SignLabel.trackingAt(44f), EPS);
        assertEquals(0.176f, SignLabel.trackingAt(22f), EPS);
    }

    @Test
    public void lineWidthAddsTheTrackingAfterEachCharacter() {
        assertEquals(100f + 6 * 0.352f, SignLabel.lineWidth(100f, 6, 44f), EPS);
        assertEquals(0f, SignLabel.lineWidth(0f, 0, 44f), EPS);
    }

    @Test
    public void aWordThatFitsKeepsTheDesignSize() {
        float fits = SignLabel.availableWidth() - 1f;
        assertEquals(SignLabel.DESIGN_SIZE,
                FitToOneLine.size(SignLabel.DESIGN_SIZE, fits, SignLabel.availableWidth(), 0f), EPS);
    }

    @Test
    public void aWiderWordGetsTheSizeAtWhichItFills() {
        // The line width is linear in the size (glyphs and tracking both scale), so the fit size makes
        // the word exactly as wide as the space.
        float wide = SignLabel.availableWidth() * 1.25f;
        float size = FitToOneLine.size(SignLabel.DESIGN_SIZE, wide, SignLabel.availableWidth(), 0f);
        assertEquals(SignLabel.DESIGN_SIZE / 1.25f, size, EPS);
        assertEquals(SignLabel.availableWidth(), wide * size / SignLabel.DESIGN_SIZE, EPS);
    }

    @Test
    public void aVeryWideWordStillFitsBecauseThereIsNoSmallestSize() {
        float wide = SignLabel.availableWidth() * 3f;
        float size = FitToOneLine.size(SignLabel.DESIGN_SIZE, wide, SignLabel.availableWidth(), 0f);
        assertTrue(size < SignLabel.DESIGN_SIZE * FitToOneLine.MIN_RATIO);
        assertEquals(SignLabel.availableWidth(), wide * size / SignLabel.DESIGN_SIZE, EPS);
    }

    /** The values in SignLabel must be the values of the animation file. */
    @Test
    public void valuesAgreeWithTheAnimationFile() throws Exception {
        String json = new String(Files.readAllBytes(
                new File("src/main/res/raw/library_animation.json").toPath()), StandardCharsets.UTF_8);
        JSONArray layers = new JSONObject(json).getJSONArray("layers");
        JSONObject label = layer(layers, SignLabel.LAYER);
        JSONObject board = layer(layers, "SIGN_BOARD");
        assertNotNull("no " + SignLabel.LAYER + " layer", label);
        assertNotNull("no SIGN_BOARD layer", board);

        // Every keyframe of the label text has the size and tracking of SignLabel, and no box (one line).
        JSONArray docs = label.getJSONObject("t").getJSONObject("d").getJSONArray("k");
        for (int i = 0; i < docs.length(); i++) {
            JSONObject doc = docs.getJSONObject(i).getJSONObject("s");
            assertEquals(SignLabel.DESIGN_SIZE, (float) doc.getDouble("s"), EPS);
            assertEquals(SignLabel.TRACKING, (float) doc.getDouble("tr"), EPS);
            assertEquals("centred text", 2, doc.getInt("j"));
            assertTrue("a text box would wrap the text", !doc.has("sz"));
        }

        JSONArray shapes = board.getJSONArray("shapes").getJSONObject(0).getJSONArray("it");
        JSONObject rect = item(shapes, "rc");
        JSONObject stroke = item(shapes, "st");
        assertNotNull(rect);
        assertNotNull(stroke);
        assertEquals(SignLabel.BOARD_WIDTH, (float) rect.getJSONObject("s").getJSONArray("k").getDouble(0), EPS);
        assertEquals(SignLabel.BOARD_STROKE, (float) stroke.getJSONObject("w").getDouble("k"), EPS);

        // The label is centred on the board, so the free space is the same on each side.
        double labelX = label.getJSONObject("ks").getJSONObject("p").getJSONArray("k").getDouble(0);
        double boardX = rect.getJSONObject("p").getJSONArray("k").getDouble(0);
        assertEquals(boardX, labelX, EPS);
    }

    private static JSONObject layer(JSONArray layers, String name) {
        for (int i = 0; i < layers.length(); i++) {
            JSONObject l = layers.optJSONObject(i);
            if (l != null && name.equals(l.optString("nm"))) return l;
        }
        return null;
    }

    private static JSONObject item(JSONArray items, String type) {
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it != null && type.equals(it.optString("ty"))) return it;
        }
        return null;
    }
}
