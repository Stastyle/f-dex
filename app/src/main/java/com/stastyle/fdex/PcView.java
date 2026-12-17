package com.stastyle.fdex;

/**
 * The size, density and bit rate of DeX in a computer's browser window. The desktop takes the
 * window's shape and its sharpness (device pixels, up to 2560 x 1600), and a density that makes
 * one DeX dp about one pixel of the computer's own interface at the Normal size setting; a
 * resolution (see {@link Resolution}) lays it out as on a window that many CSS pixels high
 * instead. Pure, so it is unit-tested.
 */
final class PcView {

    /** The longest and shortest side the video may have; the phone's encoder and Wi-Fi keep up with these. */
    static final int MAX_LONG = 2560;
    static final int MAX_SHORT = 1600;
    /** The smallest desktop, in pixels and in dp: DeX lays out a phone's screen below that. */
    static final int MIN_WIDTH = 640;
    static final int MIN_HEIGHT = 360;
    static final int MIN_DPI = Resolution.MIN_DPI;
    static final int MAX_DPI = 640;
    static final int MIN_BIT_RATE = 2_000_000;
    static final int MAX_BIT_RATE = 25_000_000;
    static final int FPS = 60;
    /**
     * Per size level (see Density): CSS pixels of the window per DeX dp. Normal makes DeX's text
     * as big as the computer's; Compact and Extra compact fit more, Large less.
     */
    static final float[] FACTORS = {0.875f, 1f, 1.25f, 0.75f};

    private PcView() {
    }

    record Fit(int width, int height, int dpi, int bitRate) {}

    /**
     * The desktop for a window of {@code cssWidth} x {@code cssHeight} CSS pixels at
     * {@code dpr} device pixels per CSS pixel, at size {@code level}, laid out for {@code lines}
     * (0 for the window's own).
     */
    static Fit fit(int cssWidth, int cssHeight, double dpr, int level, int lines, int fps) {
        if (cssWidth <= 0 || cssHeight <= 0) {
            cssWidth = 1920;
            cssHeight = 1080;
        }
        if (!(dpr > 0.25 && dpr <= 8)) dpr = 1;
        double w = cssWidth * dpr, h = cssHeight * dpr;
        double scale = Math.min(1, Math.min(MAX_LONG / Math.max(w, h), MAX_SHORT / Math.min(w, h)));
        scale = Math.max(scale, Math.max(MIN_WIDTH / w, MIN_HEIGHT / h));  // a tiny window still gets a desktop
        int width = even8(w * scale), height = even8(h * scale);
        width = Math.min(width, w >= h ? MAX_LONG : MAX_SHORT);
        height = Math.min(height, w >= h ? MAX_SHORT : MAX_LONG);
        float factor = FACTORS[level < 0 || level >= FACTORS.length ? Density.DEFAULT_LEVEL : level];
        // dp = pixels * 160 / dpi; Normal: one dp per CSS pixel of the window.
        double dpi = 160.0 * width * factor / cssWidth;
        // A resolution: as on a window that many CSS pixels high (Normal: that many dp).
        if (lines > 0) dpi = dpi * Math.min(cssWidth, cssHeight) / lines;
        // ... but never a desktop smaller than a tablet's, in dp.
        dpi = Math.min(dpi, Math.min(160.0 * width / MIN_WIDTH, 160.0 * height / MIN_HEIGHT));
        int d = (int) Math.round(Math.max(MIN_DPI, Math.min(MAX_DPI, dpi)));
        return new Fit(width, height, d, bitRate(width, height, fps));
    }

    /** About 0.1 bit per pixel per frame: sharp text at 60 fps on a busy Wi-Fi. */
    static int bitRate(int width, int height, int fps) {
        long b = (long) width * height * fps / 10;
        return (int) Math.max(MIN_BIT_RATE, Math.min(MAX_BIT_RATE, b));
    }

    /** Rounded down to a multiple of 8, as video encoders want; at least 8. */
    private static int even8(double v) {
        return Math.max(8, ((int) Math.round(v)) & ~7);
    }
}
