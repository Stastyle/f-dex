package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.media.MediaCodecInfo;

import org.junit.Test;

public class PcViewTest {

    @Test
    public void aFullHdWindowGetsItsOwnPixelsAtOneDpPerPixel() {
        PcView.Fit f = PcView.fit(1920, 1080, 1, Density.DEFAULT_LEVEL, 60);
        assertEquals(1920, f.width());
        assertEquals(1080, f.height());
        assertEquals(160, f.dpi());
        assertEquals(12_441_600, f.bitRate());
    }

    @Test
    public void aRetinaWindowIsCappedAndKeepsItsShape() {
        PcView.Fit f = PcView.fit(1512, 945, 2, Density.DEFAULT_LEVEL, 60);
        assertEquals(2560, f.width());
        assertEquals(1600, f.height());
        assertEquals(271, f.dpi());  // still one dp per CSS pixel: 2560 * 160 / 1512
        assertEquals(24_576_000, f.bitRate());
    }

    @Test
    public void sizesAreMultiplesOfEight() {
        PcView.Fit f = PcView.fit(1366, 657, 1, Density.DEFAULT_LEVEL, 60);
        assertEquals(0, f.width() % 8);
        assertEquals(0, f.height() % 8);
        assertEquals(1360, f.width());
        assertEquals(656, f.height());
    }

    @Test
    public void theSizeSettingChangesTheDensity() {
        assertEquals(140, PcView.fit(1920, 1080, 1, 0, 60).dpi());  // Compact
        assertEquals(200, PcView.fit(1920, 1080, 1, 2, 60).dpi());  // Large
        assertEquals(120, PcView.fit(1920, 1080, 1, 3, 60).dpi());  // Extra compact
        assertEquals(160, PcView.fit(1920, 1080, 1, 99, 60).dpi());  // unknown: Normal
    }

    @Test
    public void aTinyWindowStillGetsATabletSizedDesktop() {
        PcView.Fit f = PcView.fit(400, 300, 1, Density.DEFAULT_LEVEL, 60);
        assertTrue(f.width() >= PcView.MIN_WIDTH);
        assertTrue(f.height() >= PcView.MIN_HEIGHT);
        assertTrue(f.width() * 160 / f.dpi() >= PcView.MIN_WIDTH);
        assertTrue(f.height() * 160 / f.dpi() >= PcView.MIN_HEIGHT);
    }

    @Test
    public void anUltrawideWindowStaysWithinTheLimits() {
        PcView.Fit f = PcView.fit(3440, 1440, 1, Density.DEFAULT_LEVEL, 60);
        assertEquals(2560, f.width());
        assertEquals(1072, f.height());
        assertEquals(PcView.MIN_DPI, f.dpi());
    }

    @Test
    public void aPortraitWindowStaysPortrait() {
        PcView.Fit f = PcView.fit(900, 1600, 2, Density.DEFAULT_LEVEL, 60);
        assertTrue(f.height() > f.width());
        assertTrue(f.width() <= PcView.MAX_SHORT);
        assertTrue(f.height() <= PcView.MAX_LONG);
    }

    @Test
    public void nonsenseFromThePageGetsADefault() {
        PcView.Fit f = PcView.fit(0, -5, Double.NaN, Density.DEFAULT_LEVEL, 60);
        assertEquals(1920, f.width());
        assertEquals(1080, f.height());
    }

    @Test
    public void bitRateIsClamped() {
        assertEquals(PcView.MIN_BIT_RATE, PcView.bitRate(640, 360, 30));
        assertEquals(PcView.MAX_BIT_RATE, PcView.bitRate(3840, 2160, 60));
    }

    @Test
    public void avcLevelsStayTheSameForTheTv() {
        assertEquals(MediaCodecInfo.CodecProfileLevel.AVCLevel41, VideoCapture.avcLevel(1920, 1080, 30));
        assertEquals(MediaCodecInfo.CodecProfileLevel.AVCLevel42, VideoCapture.avcLevel(1920, 1080, 60));
        assertEquals(MediaCodecInfo.CodecProfileLevel.AVCLevel42, VideoCapture.avcLevel(1920, 1080, 45));
    }

    @Test
    public void avcLevelsForBiggerWindows() {
        assertEquals(MediaCodecInfo.CodecProfileLevel.AVCLevel51, VideoCapture.avcLevel(2560, 1600, 60));
        assertEquals(MediaCodecInfo.CodecProfileLevel.AVCLevel5, VideoCapture.avcLevel(2560, 1440, 30));
        assertEquals(MediaCodecInfo.CodecProfileLevel.AVCLevel41, VideoCapture.avcLevel(1280, 720, 60));
        assertEquals(MediaCodecInfo.CodecProfileLevel.AVCLevel52, VideoCapture.avcLevel(3840, 2160, 60));
    }
}
