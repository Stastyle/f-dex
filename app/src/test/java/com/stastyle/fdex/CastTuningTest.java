package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CastTuningTest {

    @Test
    public void unsetKeysKeepTheirDefaults() {
        CastTuning t = CastTuning.parse("fps=60 delay=60");
        assertEquals(60, t.fps);
        assertEquals(60, t.delayMs);
        assertEquals(CastTuning.DEFAULT.bitRate, t.bitRate);
        assertTrue(t.audio);
        assertFalse(t.eventLog);
    }

    @Test
    public void parsesCommasAndClampsValues() {
        CastTuning t = CastTuning.parse(" fps=120,delay=5, kbps=9000,audio=0,log=1 ");
        assertEquals(60, t.fps);
        assertEquals(20, t.delayMs);
        assertEquals(9_000_000, t.bitRate);
        assertFalse(t.audio);
        assertTrue(t.eventLog);
        assertEquals("fps=60 delay=20 kbps=9000 audio=0 log=1", t.toString());
    }

    @Test
    public void skipsWhatItDoesNotKnow() {
        assertEquals(CastTuning.DEFAULT.toString(), CastTuning.parse("fps=x =3 delay speed=2").toString());
    }
}
