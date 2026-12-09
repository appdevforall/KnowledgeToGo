package org.appdevforall.k2go.screensaver.domain;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

public class ScreenPlacesTest {

    private static final float W = 1080f, H = 2400f, BOX_W = 500f, BOX_H = 800f, M = 48f;

    @Test
    public void everyPlaceKeepsTheBoxInsideTheMargins() {
        for (long c = 0; c < ScreenPlaces.COUNT; c++) {
            float[] p = ScreenPlaces.place(c, BOX_W, BOX_H, W, H, M);
            assertTrue(p[0] >= M && p[0] + BOX_W <= W - M);
            assertTrue(p[1] >= M && p[1] + BOX_H <= H - M);
        }
    }

    @Test
    public void thePlacesAreAllDifferentAndThenRepeat() {
        Set<String> seen = new HashSet<>();
        for (long c = 0; c < ScreenPlaces.COUNT; c++) {
            float[] p = ScreenPlaces.place(c, BOX_W, BOX_H, W, H, M);
            seen.add(Math.round(p[0]) + "," + Math.round(p[1]));
        }
        assertEquals(ScreenPlaces.COUNT, seen.size());
        assertArrayEquals(ScreenPlaces.place(0, BOX_W, BOX_H, W, H, M),
                ScreenPlaces.place(ScreenPlaces.COUNT, BOX_W, BOX_H, W, H, M), 0f);
    }

    @Test
    public void thePlacesReachEveryEdge() {
        float minX = Float.MAX_VALUE, maxX = 0f, minY = Float.MAX_VALUE, maxY = 0f;
        for (long c = 0; c < ScreenPlaces.COUNT; c++) {
            float[] p = ScreenPlaces.place(c, BOX_W, BOX_H, W, H, M);
            minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]);
            minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]);
        }
        assertEquals(M, minX, 0.01f);
        assertEquals(W - M - BOX_W, maxX, 0.01f);
        assertEquals(M, minY, 0.01f);
        assertEquals(H - M - BOX_H, maxY, 0.01f);
    }

    @Test
    public void aBoxLargerThanTheScreenIsCentred() {
        float[] p = ScreenPlaces.place(3, 1200f, 800f, W, H, M);
        assertEquals((W - 1200f) / 2f, p[0], 0.001f);
    }

    @Test
    public void aNegativeCycleStillGivesAValidPlace() {
        assertArrayEquals(ScreenPlaces.place(ScreenPlaces.COUNT - 1, BOX_W, BOX_H, W, H, M),
                ScreenPlaces.place(-1, BOX_W, BOX_H, W, H, M), 0f);
    }
}
