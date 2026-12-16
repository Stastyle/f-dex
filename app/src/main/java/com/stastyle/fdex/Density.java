package com.stastyle.fdex;

import android.content.Context;

/**
 * The DeX desktop's density, as a share of the phone's own: lower packs more onto the screen.
 * "Normal" gives 320 dpi on the Fold's inner screen at its 420 dpi default.
 */
final class Density {

    static final float[] FACTORS = {0.65f, 0.762f, 0.9f};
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

    static int level(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_LEVEL, DEFAULT_LEVEL);
    }

    static void setLevel(Context context, int level) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_LEVEL, level).apply();
    }

    /** The density to give the DeX display, for the screen {@code context} is shown on. */
    static int dpi(Context context) {
        return dpi(context.getResources().getConfiguration().densityDpi, level(context));
    }
}
