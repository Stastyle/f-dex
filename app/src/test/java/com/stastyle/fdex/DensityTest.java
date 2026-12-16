package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;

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
    public void carNormalIsTheCarsOwnDensity() {
        assertEquals(160, Density.carDpi(160, 720, 1));
        assertEquals(213, Density.carDpi(213, 720, 1));
    }

    @Test
    public void carLevelsScaleLikeThePhones() {
        assertEquals(136, Density.carDpi(160, 720, 0));
        assertEquals(189, Density.carDpi(160, 720, 2));
        assertEquals(120, Density.carDpi(160, 720, 3));
    }

    @Test
    public void carDesktopIsNeverTooShort() {
        // 480 px tall: at most 142 dpi, so the desktop is at least 540 dp tall.
        assertEquals(142, Density.carDpi(160, 480, 1));
        assertEquals(213, Density.carDpi(320, 720, 1));
        // The floor wins on a tiny screen.
        assertEquals(120, Density.carDpi(160, 300, 1));
    }

    @Test
    public void carWithoutADensityIsMedium() {
        assertEquals(160, Density.carDpi(0, 1080, 1));
        assertEquals(Density.carDpi(160, 1080, 1), Density.carDpi(160, 1080, 9));
    }
}
