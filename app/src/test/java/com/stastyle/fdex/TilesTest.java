package com.stastyle.fdex;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TilesTest {

    private static final String PKG = "com.stastyle.fdex";
    private static final String DEX = "com.stastyle.fdex.FdexTileService";
    private static final String CAST = "com.stastyle.fdex.CastTileService";

    @Test
    public void findsATileAnywhereInTheList() {
        String tiles = "wifi,bt,custom(com.stastyle.fdex/.FdexTileService),flashlight";
        assertTrue(Tiles.listed(tiles, PKG, DEX));
        assertFalse(Tiles.listed(tiles, PKG, CAST));
        assertTrue(Tiles.listed("custom(com.stastyle.fdex/.CastTileService)", PKG, CAST));
    }

    @Test
    public void acceptsTheFullClassName() {
        assertTrue(Tiles.listed("wifi,custom(com.stastyle.fdex/com.stastyle.fdex.CastTileService)", PKG, CAST));
    }

    @Test
    public void otherAppsAndSimilarNamesDoNotCount() {
        assertFalse(Tiles.listed("custom(com.other/.FdexTileService)", PKG, DEX));
        assertFalse(Tiles.listed("custom(com.stastyle.fdex/.FdexTileServiceOld)", PKG, DEX));
        assertFalse(Tiles.listed("wifi,bt,location", PKG, DEX));
        assertFalse(Tiles.listed("", PKG, DEX));
    }
}
