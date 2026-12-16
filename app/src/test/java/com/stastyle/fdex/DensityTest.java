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
}
