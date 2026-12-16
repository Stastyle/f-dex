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

    // A desktop 1600 x 600 at 160 dpi: the taskbar is the bottom 44 px, a title bar 36 px.
    private static final int[] TWO = {
            100, 50, 700, 450, 0,     // in front, without the focus
            400, 100, 1200, 500, 1};  // behind it, with the focus

    @Test
    public void theWheelScrollsWhereTheUserTappedInAWindow() {
        assertSpot(300, 200, CarGestures.scrollSpot(300, 200, TWO, 1600, 600, 160));
        // Where the windows overlap, the front one is under the wheel: still the spot tapped.
        assertSpot(500, 300, CarGestures.scrollSpot(500, 300, TWO, 1600, 600, 160));
        assertSpot(1000, 300, CarGestures.scrollSpot(1000, 300, TWO, 1600, 600, 160));
    }

    @Test
    public void elsewhereItScrollsTheFocusedWindow() {
        // Tapped on the desktop, on the taskbar, or not at all: the middle of the focused
        // window, below its title bar.
        float[] middle = {800, (100 + 36 + 500) / 2f};
        assertSpot(middle[0], middle[1], CarGestures.scrollSpot(1400, 80, TWO, 1600, 600, 160));
        assertSpot(middle[0], middle[1], CarGestures.scrollSpot(30, 580, TWO, 1600, 600, 160));
        assertSpot(middle[0], middle[1], CarGestures.scrollSpot(-1, -1, TWO, 1600, 600, 160));
        // Without a focused window, the front one.
        int[] none = {100, 50, 700, 450, 0, 400, 100, 1200, 500, 0};
        assertSpot(400, (50 + 36 + 450) / 2f, CarGestures.scrollSpot(-1, -1, none, 1600, 600, 160));
    }

    @Test
    public void aTitleBarTappedScrollsItsWindow() {
        assertSpot(400, (50 + 36 + 450) / 2f, CarGestures.scrollSpot(600, 60, TWO, 1600, 600, 160));
    }

    @Test
    public void aMaximizedWindowIsScrolledAboveTheTaskbar() {
        int[] max = {0, 0, 1600, 556, 1};
        assertSpot(800, (36 + 556) / 2f, CarGestures.scrollSpot(1580, 10, max, 1600, 600, 160));
    }

    @Test
    public void withoutWindowsTheSpotTappedOrTheMiddle() {
        assertSpot(300, 200, CarGestures.scrollSpot(300, 200, new int[0], 1600, 600, 160));
        assertSpot(300, 200, CarGestures.scrollSpot(300, 200, null, 1600, 600, 160));
        assertSpot(800, 278, CarGestures.scrollSpot(30, 580, null, 1600, 600, 160));
    }

    @Test
    public void aFlingGlidesOnTheWayTheSwipeWent() {
        assertEquals(1000f, CarGestures.glideSpeed(-1000, 50), 0);
        assertEquals(-1000f, CarGestures.glideSpeed(-1000, -50), 0);
        assertEquals(-1000f, CarGestures.glideSpeed(1000, -50), 0);
        assertEquals(0f, CarGestures.glideSpeed(1000, 0), 0);
    }

    @Test
    public void aGlideSlowsDownAndEnds() {
        // All the way it moves speed x GLIDE_MS; the first steps the most.
        float all = CarGestures.glide(2000, 0, 100_000);
        assertEquals(2000 * CarGestures.GLIDE_MS / 1000, all, 0.01);
        assertTrue(CarGestures.glide(2000, 0, 16) > CarGestures.glide(2000, 16, 32));
        assertEquals(-CarGestures.glide(2000, 0, 16), CarGestures.glide(-2000, 0, 16), 1e-4);
        // It ends when it is down to 40 dp a second: ln(2000 / 40) x 325 ms.
        assertEquals(Math.round(325 * Math.log(50)), CarGestures.glideMs(2000, 160));
        assertEquals(0, CarGestures.glideMs(30, 160));
    }

    private static void assertSpot(float x, float y, float[] spot) {
        assertEquals(x, spot[0], 0.01);
        assertEquals(y, spot[1], 0.01);
    }
}
