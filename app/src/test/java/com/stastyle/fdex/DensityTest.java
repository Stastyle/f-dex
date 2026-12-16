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
        assertEquals(Density.dpi(420, Density.DEFAULT_LEVEL), Density.dpi(420, 7));
        assertEquals(Density.dpi(420, Density.DEFAULT_LEVEL), Density.dpi(420, -1));
    }

    @Test
    public void neverBelowTheFloor() {
        assertEquals(120, Density.dpi(100, 0));
    }
}
