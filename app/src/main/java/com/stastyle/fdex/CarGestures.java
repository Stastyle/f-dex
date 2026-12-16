package com.stastyle.fdex;

/**
 * What the touches on the car's screen mean for DeX, apart from Android Auto so it is
 * unit-tested. Android Auto hands a navigation app's map only gestures it has already made out:
 * a tap with its spot, a swipe as distances, a pinch as steps of scale, and a double tap as a
 * single step of zooming in, and a fling as its speed when the finger leaves. DeX gets a tap as a
 * touch there, a double tap as two quick touches, and a swipe as the mouse wheel over what it
 * should scroll (see {@link #scrollSpot}), gliding on after a fling.
 */
final class CarGestures {

    /** One notch of Android's mouse wheel scrolls this far, in dp (config_verticalScrollFactor). */
    static final float NOTCH_DP = 64;
    /** A scale step with no other this close is a double tap; a pinch sends a run of them. */
    static final long SETTLE_MS = 250;
    /** DeX's taskbar along the bottom of the desktop, and the title bar atop a window, in dp. */
    static final float TASKBAR_DP = 44;
    static final float CAPTION_DP = 36;
    /** A fling's glide slows by a factor of e every this many ms, as Android's lists do. */
    static final float GLIDE_MS = 325;
    /** A glide ends once it is slower than this, in dp a second. */
    static final float GLIDE_END_DP = 40;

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

    /**
     * Where the mouse wheel scrolls for a swipe on a desktop {@code width} by {@code height} at
     * {@code dpi}: at the last spot tapped ({@code x}, {@code y}; negative if none) if it is in
     * a window of an app, below its title bar, as it is where the user works; otherwise in the
     * middle of the app's window that has the focus (or the front one), since the wheel over
     * the desktop, the taskbar or a title bar scrolls nothing. {@code windows}: the apps'
     * windows, the front one first, as {@link DexController#appWindows} gives them; null if
     * unknown. Returns {x, y}.
     */
    static float[] scrollSpot(float x, float y, int[] windows, int width, int height, int dpi) {
        float bottom = height - TASKBAR_DP * dpi / 160f;
        float caption = CAPTION_DP * dpi / 160f;
        boolean known = x >= 0 && y >= 0 && y < bottom;
        int front = -1;
        if (windows != null) {
            for (int i = 0; i + 4 < windows.length; i += 5) {
                boolean in = x >= windows[i] && x < windows[i + 2] && y >= windows[i + 1] && y < windows[i + 3];
                if (known && in) {
                    if (y >= windows[i + 1] + caption) return new float[]{x, y};
                    front = i;
                    break;
                }
                if (front < 0 || windows[i + 4] == 1 && windows[front + 4] != 1) front = i;
            }
        }
        if (front < 0) {
            return known ? new float[]{x, y} : new float[]{width / 2f, Math.max(0, bottom) / 2f};
        }
        float top = Math.max(0, windows[front + 1]) + caption;
        float low = Math.min(bottom, windows[front + 3]);
        float cy = top < low ? (top + low) / 2 : (windows[front + 1] + windows[front + 3]) / 2f;
        float cx = (Math.max(0, windows[front]) + Math.min(width, windows[front + 2])) / 2f;
        return new float[]{clamp(cx, width), clamp(cy, height)};
    }

    /**
     * A fling's speed, {@code velocity} pixels a second, as onScroll's distances go: along
     * the swipe that ended in it, which moved {@code swiped} pixels that way. 0 if it did not.
     */
    static float glideSpeed(float velocity, float swiped) {
        return Math.signum(swiped) * Math.abs(velocity);
    }

    /** How long, in ms, a glide at {@code speed} pixels a second goes on, on a desktop at {@code dpi}. */
    static long glideMs(float speed, int dpi) {
        float end = GLIDE_END_DP * dpi / 160f;
        float v = Math.abs(speed);
        return v > end ? Math.round(GLIDE_MS * Math.log(v / end)) : 0;
    }

    /** How far, in pixels, a glide at {@code speed} pixels a second moves from {@code t0} to {@code t1} ms. */
    static float glide(float speed, long t0, long t1) {
        return speed * GLIDE_MS / 1000f * (float) (Math.exp(-t0 / GLIDE_MS) - Math.exp(-t1 / GLIDE_MS));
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
