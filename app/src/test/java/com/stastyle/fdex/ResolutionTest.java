package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ResolutionTest {

    @Test
    public void automaticKeepsTheDensity() {
        assertEquals(213, Resolution.scale(213, 1080, 0));
        assertEquals(213, Resolution.scale(213, 1080, 1080));
    }

    @Test
    public void moreLinesFitMoreFewerMakeItBigger() {
        assertEquals(160, Resolution.scale(213, 1080, 1440));  // the TV at Normal, 1440p
        assertEquals(320, Resolution.scale(213, 1080, 720));
    }

    @Test
    public void theCarAt1080LinesFitsMore() {
        // Extra compact on a 1782 x 645 car screen: 191 dpi, a desktop 540 dp high; at 1080p 905 dp.
        assertEquals(114, Resolution.scale(Density.carDpi(1782, 645, 3), 645, 1080));
    }

    @Test
    public void neverBelowTheFloor() {
        assertEquals(Resolution.MIN_DPI, Resolution.scale(120, 1080, 2160));
    }

    @Test
    public void aScreenOfUnknownSizeKeepsTheDensity() {
        assertEquals(252, Resolution.scale(252, 0, 1080));
    }
}
