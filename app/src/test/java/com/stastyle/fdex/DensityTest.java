package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DensityTest {

    @Test
    public void normalOnFoldInnerScreenIs320() {
        assertEquals(320, Density.dpi(420, 1));
    }

    @Test
    public void levelsGrowWithTheFactor() {
        assertEquals(273, Density.dpi(420, 0));
        assertEquals(378, Density.dpi(420, 2));
    }

    @Test
    public void unknownLevelFallsBackToNormal() {
        assertEquals(231, Density.dpi(420, 3));
        assertEquals(Density.dpi(420, Density.DEFAULT_LEVEL), Density.dpi(420, 7));
        assertEquals(Density.dpi(420, Density.DEFAULT_LEVEL), Density.dpi(420, -1));
    }

    @Test
    public void neverBelowTheFloor() {
        assertEquals(120, Density.dpi(100, 0));
    }

    @Test
    public void tvNormalIsTvdpi() {
        assertEquals(213, Density.tvDpi(1));
        assertEquals(160, Density.tvDpi(0));
        assertEquals(266, Density.tvDpi(2));
        assertEquals(120, Density.tvDpi(3));
    }

    @Test
    public void tvUnknownLevelFallsBackToNormal() {
        assertEquals(Density.tvDpi(Density.DEFAULT_LEVEL), Density.tvDpi(5));
        assertEquals(Density.tvDpi(Density.DEFAULT_LEVEL), Density.tvDpi(-1));
    }

    @Test
    public void carLevelsSetTheDesktopsHeight() {
        // The car in the first test: 1782 x 645 at 213 dpi. Tiny was all v1.05.01 gave.
        assertEquals(191, Density.carDpi(1782, 645, 3));
        assertEquals(220, Density.carDpi(1782, 645, 0));
        assertEquals(252, Density.carDpi(1782, 645, 1));
        assertEquals(287, Density.carDpi(1782, 645, 2));
    }

    @Test
    public void carLevelsGrowFromTinyToLarge() {
        int last = 0;
        for (int level : Hero.SEGMENT_LEVELS) {
            int dpi = Density.carDpi(1920, 720, level);
            assertTrue(dpi > last);
            last = dpi;
        }
    }

    @Test
    public void carUsesTheShorterSide() {
        assertEquals(Density.carDpi(1782, 645, 1), Density.carDpi(645, 1782, 1));
        // 800 x 480: a 410 dp tall desktop at Normal.
        assertEquals(187, Density.carDpi(800, 480, 1));
    }

    @Test
    public void carHasAFloorAndANormal() {
        assertEquals(120, Density.carDpi(400, 300, 3));
        assertEquals(Density.carDpi(1782, 645, Density.DEFAULT_LEVEL), Density.carDpi(1782, 645, 9));
        assertEquals(Density.carDpi(1782, 645, Density.DEFAULT_LEVEL), Density.carDpi(1782, 645, -1));
    }
}
