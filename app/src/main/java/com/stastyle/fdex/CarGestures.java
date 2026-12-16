package com.stastyle.fdex;

/**
 * What the touches on the car's screen mean for DeX, apart from Android Auto so it is
 * unit-tested. Android Auto hands a navigation app's map only gestures it has already made out:
 * a tap with its spot, a swipe as distances, a pinch as steps of scale, and a double tap as a
 * single step of zooming in. DeX gets a tap as a touch there, a swipe as the mouse wheel at the
 * last spot tapped, and a double tap as two quick touches.
 */
final class CarGestures {

    /** One notch of Android's mouse wheel scrolls this far, in dp (config_verticalScrollFactor). */
    static final float NOTCH_DP = 64;
    /** A scale step with no other this close is a double tap; a pinch sends a run of them. */
    static final long SETTLE_MS = 250;

    private long lastScale = Long.MIN_VALUE / 2;
    private int run;

    /**
     * A swipe of {@code distanceX}, {@code distanceY} pixels since the last one (positive when
     * the finger moves left or up, as GestureDetector's) as the mouse wheel's {horizontal,
     * vertical} notches on a desktop at {@code dpi}, so that the content follows the finger.
     */
    static float[] wheel(float distanceX, float distanceY, int dpi) {
        float px = NOTCH_DP * dpi / 160f;
        return new float[]{distanceX / px, -distanceY / px};
    }

    /** A spot on the car's screen, inside a desktop {@code size} pixels across; 0 if unknown. */
    static float clamp(float v, int size) {
        if (!(v >= 0)) return 0;  // also NaN
        return Math.min(size - 1, v);
    }

    /**
     * A scale step at {@code now}: true if it may be a double tap (zooming in, at a known spot,
     * not part of a run); it is one if {@link #settled} {@link #SETTLE_MS} later.
     */
    boolean scale(long now, float focusX, float focusY, float factor) {
        boolean alone = now - lastScale >= SETTLE_MS;
        run = alone ? 1 : run + 1;
        lastScale = now;
        return alone && factor > 1 && focusX >= 0 && focusY >= 0;
    }

    /** True if, at {@code now}, the last scale step has stayed alone for {@link #SETTLE_MS}. */
    boolean settled(long now) {
        return run == 1 && now - lastScale >= SETTLE_MS;
    }
}
