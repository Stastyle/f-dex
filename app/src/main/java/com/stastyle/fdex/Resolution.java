package com.stastyle.fdex;

import android.content.Context;

import java.util.Locale;

/**
 * How many lines DeX lays its desktop out for, per kind of screen (a computer, the TV, the car);
 * Automatic keeps the screen's own. More lines fit more on the screen, with smaller text and
 * icons; fewer make them bigger. DeX still draws at the screen's own pixels, so it stays sharp:
 * only its density changes. The desktop size setting (see {@link Density}) zooms on top of it.
 */
final class Resolution {

    /** The choices, in lines along the screen's shorter side; 0 is Automatic. */
    static final int[] LINES = {0, 720, 900, 1080, 1440, 2160};
    /** The lowest density it takes DeX to: a 4K desktop on a 1080p TV. */
    static final int MIN_DPI = 80;
    private static final String KEY = "resolution_";

    private Resolution() {
    }

    /**
     * {@code dpi}, the density on a screen {@code nativeLines} high, for a desktop laid out as if
     * the screen had {@code lines}: everything is nativeLines / lines times as big.
     */
    static int scale(int dpi, int nativeLines, int lines) {
        if (lines <= 0 || nativeLines <= 0) return dpi;
        return Math.max(MIN_DPI, Math.round(dpi * nativeLines / (float) lines));
    }

    /** The lines chosen for DeX on {@code where}; 0 for Automatic. */
    static int lines(Context context, DexController.Where where) {
        return Density.prefs(context).getInt(key(where), 0);
    }

    static void setLines(Context context, DexController.Where where, int lines) {
        Density.prefs(context).edit().putInt(key(where), lines).apply();
    }

    private static String key(DexController.Where where) {
        return KEY + where.name().toLowerCase(Locale.ROOT);
    }
}
