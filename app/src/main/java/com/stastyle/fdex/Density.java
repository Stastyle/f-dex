package com.stastyle.fdex;

import android.content.Context;

/**
 * The DeX desktop's density, as a share of the phone's own: lower packs more onto the screen.
 * "Normal" gives 320 dpi on the Fold's inner screen at its 420 dpi default.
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

    static int tvDpi(int level) {
        return TV_DPI[level < 0 || level >= TV_DPI.length ? DEFAULT_LEVEL : level];
    }

    /** The density of DeX on the TV while casting. */
    static int tvDpi(Context context) {
        return tvDpi(level(context));
    }

    /** The shortest desktop DeX gets on the car's screen, in dp: below it, DeX gets cramped. */
    static final int CAR_MIN_DP = 540;
    /** The car's density when Android Auto does not tell it. */
    private static final int CAR_DEFAULT_DPI = 160;

    /**
     * The density of DeX on the car's screen, {@code height} pixels tall at {@code carDpi}: Normal
     * is the car's own density, the other levels as much denser or sparser as on the phone, and
     * never so sparse that the desktop is shorter than {@link #CAR_MIN_DP}.
     */
    static int carDpi(int carDpi, int height, int level) {
        if (level < 0 || level >= FACTORS.length) level = DEFAULT_LEVEL;
        int base = carDpi > 0 ? carDpi : CAR_DEFAULT_DPI;
        int dpi = Math.round(base * FACTORS[level] / FACTORS[DEFAULT_LEVEL]);
        int most = height * 160 / CAR_MIN_DP;
        return Math.max(MIN_DPI, Math.min(most, dpi));
    }
}
