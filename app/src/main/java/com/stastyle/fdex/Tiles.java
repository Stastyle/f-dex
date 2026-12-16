package com.stastyle.fdex;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Whether each quick-settings tile is in the user's quick settings. The tiles report it (added,
 * removed, or shown), but a tile on a later page of quick settings is never shown, so with
 * Shizuku the system's own list is read too; apps have no call to ask.
 */
final class Tiles {

    private static final String PREFS = "tiles";

    private Tiles() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean added(Context c, Class<?> tile) {
        return prefs(c).getBoolean(key(tile), false);
    }

    static void setAdded(Context c, Class<?> tile, boolean added) {
        if (added(c, tile) != added) prefs(c).edit().putBoolean(key(tile), added).apply();
    }

    /** Reads the tiles in quick settings through Shizuku. Blocking; does nothing without Shizuku. */
    static void sync(Context c) {
        String tiles = ShizukuShell.output("settings", "get", "secure", "sysui_qs_tiles");
        if (tiles == null || tiles.isEmpty() || tiles.equals("null")) return;
        for (Class<?> tile : new Class<?>[]{FdexTileService.class, CastTileService.class}) {
            setAdded(c, tile, listed(tiles, c.getPackageName(), tile.getName()));
        }
    }

    /**
     * Whether {@code tiles}, the comma-separated list in the {@code sysui_qs_tiles} setting, has
     * the tile service {@code cls} of {@code pkg}; SystemUI writes it as {@code custom(pkg/.Cls)}.
     */
    static boolean listed(String tiles, String pkg, String cls) {
        String relative = cls.startsWith(pkg + ".") ? cls.substring(pkg.length()) : cls;
        for (String t : tiles.split(",")) {
            t = t.trim();
            if (t.equals("custom(" + pkg + "/" + cls + ")") || t.equals("custom(" + pkg + "/" + relative + ")")) {
                return true;
            }
        }
        return false;
    }

    /** Fixed keys, so renaming a class does not forget its tile. */
    private static String key(Class<?> tile) {
        return tile == CastTileService.class ? "cast" : "dex";
    }
}
