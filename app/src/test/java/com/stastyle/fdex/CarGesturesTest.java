package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CarGesturesTest {

    @Test
    public void theContentFollowsTheFinger() {
        // The finger moves up 64 px at 160 dpi: one notch down (negative vertical scroll).
        float[] w = CarGestures.wheel(0, 64, 160);
        assertEquals(0f, w[0], 1e-6);
        assertEquals(-1f, w[1], 1e-6);
        // The finger moves left: the content to the right comes in.
        assertEquals(0.5f, CarGestures.wheel(32, 0, 160)[0], 1e-6);
    }

    @Test
    public void aNotchIsFartherOnADenserDesktop() {
        assertEquals(-0.5f, CarGestures.wheel(0, 64, 320)[1], 1e-6);
        assertEquals(1f, CarGestures.wheel(0, -128, 320)[1], 1e-6);
    }

    @Test
    public void spotsStayOnTheDesktop() {
        assertEquals(0f, CarGestures.clamp(-5, 800), 0);
        assertEquals(0f, CarGestures.clamp(Float.NaN, 800), 0);
        assertEquals(799f, CarGestures.clamp(900, 800), 0);
        assertEquals(400.5f, CarGestures.clamp(400.5f, 800), 0);
    }

    @Test
    public void aLoneZoomInIsADoubleTap() {
        CarGestures g = new CarGestures();
        assertTrue(g.scale(1000, 300, 200, 2f));
        assertFalse(g.settled(1000 + CarGestures.SETTLE_MS - 1));
        assertTrue(g.settled(1000 + CarGestures.SETTLE_MS));
    }

    @Test
    public void aPinchIsNoDoubleTap() {
        CarGestures g = new CarGestures();
        assertTrue(g.scale(1000, 300, 200, 1.05f));
        assertFalse(g.scale(1016, 300, 200, 1.06f));
        assertFalse(g.scale(1032, 300, 200, 1.04f));
        assertFalse(g.settled(1032 + CarGestures.SETTLE_MS));
        // A double tap later on is one again.
        assertTrue(g.scale(5000, 10, 20, 2f));
        assertTrue(g.settled(5000 + CarGestures.SETTLE_MS));
    }

    @Test
    public void zoomingOutOrNowhereIsNoDoubleTap() {
        assertFalse(new CarGestures().scale(1000, 300, 200, 0.5f));
        assertFalse(new CarGestures().scale(1000, -1, -1, 2f));
    }
}
