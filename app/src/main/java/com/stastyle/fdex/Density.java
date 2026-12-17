package com.stastyle.fdex;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The DeX desktop's density, as a share of the phone's own: lower packs more onto the screen.
 * "Normal" gives 320 dpi on the Fold's inner screen at its 420 dpi default. On the TV, in the car
 * and on a computer the resolution setting (see {@link Resolution}) comes on top.
 */
final class Density {

    /**
     * Per level, as stored in the settings: Compact, Normal, Large, then Extra compact (added
     * last so saved levels keep their meaning).
     */
    static final float[] FACTORS = {0.65f, 0.762f, 0.9f, 0.55f};
    /**
     * On a 1080p TV, per level: Normal (tvdpi) gives a 1442 x 811 dp desktop, Extra compact a
     * 2560 x 1440 dp one.
     */
    static final int[] TV_DPI = {160, 213, 266, 120};
    static final int DEFAULT_LEVEL = 1;
    private static final int MIN_DPI = 120;
    private static final String PREFS = "fdex";
    private static final String KEY_LEVEL = "density_level";

    private Density() {
    }

    static int dpi(int phoneDpi, int level) {
        if (level < 0 || level >= FACTORS.length) level = DEFAULT_LEVEL;
        return Math.max(MIN_DPI, Math.round(phoneDpi * FACTORS[level]));
    }

    /** Where the size and resolution settings are kept. */
    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static int level(Context context) {
        return prefs(context).getInt(KEY_LEVEL, DEFAULT_LEVEL);
    }

    static void setLevel(Context context, int level) {
        prefs(context).edit().putInt(KEY_LEVEL, level).apply();
    }

    /** The density to give the DeX display, for the screen {@code context} is shown on. */
    static int dpi(Context context) {
        return dpi(context.getResources().getConfiguration().densityDpi, level(context));
    }

    static int tvDpi(int level) {
        return TV_DPI[level < 0 || level >= TV_DPI.length ? DEFAULT_LEVEL : level];
    }

    /** The density of DeX on the TV while casting, at its 1080 lines and the resolution chosen for it. */
    static int tvDpi(Context context) {
        return Resolution.scale(tvDpi(level(context)), VideoCapture.HEIGHT,
                Resolution.lines(context, DexController.Where.TV));
    }

    /**
     * On the car's screen, per level: how tall the desktop is, in dp, along the screen's shorter
     * side. Android Auto's own density is no guide here: at it the desktop looks tiny from the
     * driver's seat. Large keeps windows above DeX's smallest (304 dp) with the taskbar under them.
     */
    static final int[] CAR_DP = {470, 410, 360, 540};

    /** The density of DeX on a car's screen {@code width} x {@code height} pixels. */
    static int carDpi(int width, int height, int level) {
        if (level < 0 || level >= CAR_DP.length) level = DEFAULT_LEVEL;
        int side = Math.min(width, height);
        return Math.max(MIN_DPI, Math.round(side * 160f / CAR_DP[level]));
    }

    /** As {@link #carDpi(int, int, int)}, at the size and the resolution chosen for the car. */
    static int carDpi(Context context, int width, int height) {
        return Resolution.scale(carDpi(width, height, level(context)), Math.min(width, height),
                Resolution.lines(context, DexController.Where.CAR));
    }
}
