package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HeroTest {

    private static Hero.Mode mode(DexController.State dex, boolean onTv, CastController.State cast) {
        return Hero.mode(dex, onTv, cast);
    }

    @Test
    public void nothingRunningIsIdle() {
        assertEquals(Hero.Mode.IDLE, mode(DexController.State.OFF, false, CastController.State.OFF));
    }

    @Test
    public void dexOnThePhone() {
        assertEquals(Hero.Mode.DEX_STARTING, mode(DexController.State.CONNECTING, false, CastController.State.OFF));
        assertEquals(Hero.Mode.DEX_ON_PHONE, mode(DexController.State.ON, false, CastController.State.OFF));
    }

    @Test
    public void castingWinsOverDexOnThePhone() {
        assertEquals(Hero.Mode.CONNECTING, mode(DexController.State.ON, false, CastController.State.CONNECTING));
        assertEquals(Hero.Mode.MIRRORING, mode(DexController.State.ON, false, CastController.State.ON));
        assertEquals(Hero.Mode.MIRRORING, mode(DexController.State.OFF, false, CastController.State.ON));
    }

    @Test
    public void dexOnTheTv() {
        assertEquals(Hero.Mode.DEX_ON_TV, mode(DexController.State.ON, true, CastController.State.ON));
    }

    @Test
    public void idleOffersBothScreens() {
        assertEquals(Hero.Action.OPEN_DEX, Hero.primary(Hero.Mode.IDLE));
        assertEquals(Hero.Action.CAST, Hero.secondary(Hero.Mode.IDLE));
        assertEquals(Hero.Action.CHOOSE_TV, Hero.link(Hero.Mode.IDLE));
    }

    @Test
    public void dexOnThePhoneCanReturnStopOrMove() {
        assertEquals(Hero.Action.OPEN_DEX, Hero.primary(Hero.Mode.DEX_ON_PHONE));
        assertEquals(Hero.Action.STOP_DEX, Hero.secondary(Hero.Mode.DEX_ON_PHONE));
        assertEquals(Hero.Action.CAST, Hero.link(Hero.Mode.DEX_ON_PHONE));
    }

    @Test
    public void startingDexCanOnlyBeStopped() {
        assertEquals(Hero.Action.NONE, Hero.primary(Hero.Mode.DEX_STARTING));
        assertEquals(Hero.Action.STOP_DEX, Hero.secondary(Hero.Mode.DEX_STARTING));
        assertEquals(Hero.Action.NONE, Hero.link(Hero.Mode.DEX_STARTING));
    }

    @Test
    public void castingOffersTheTouchpadOnlyForDex() {
        assertEquals(Hero.Action.TOUCHPAD, Hero.primary(Hero.Mode.DEX_ON_TV));
        assertEquals(Hero.Action.NONE, Hero.primary(Hero.Mode.MIRRORING));
        assertEquals(Hero.Action.NONE, Hero.primary(Hero.Mode.CONNECTING));
        for (Hero.Mode m : new Hero.Mode[]{Hero.Mode.CONNECTING, Hero.Mode.DEX_ON_TV, Hero.Mode.MIRRORING}) {
            assertEquals(Hero.Action.STOP_CAST, Hero.secondary(m));
            assertEquals(Hero.Action.NONE, Hero.link(m));
            assertTrue(Hero.casting(m));
        }
    }

    @Test
    public void dexAloneIsNotCasting() {
        for (Hero.Mode m : new Hero.Mode[]{Hero.Mode.IDLE, Hero.Mode.DEX_STARTING, Hero.Mode.DEX_ON_PHONE}) {
            assertFalse(Hero.casting(m));
        }
    }

    @Test
    public void aRealNameIsShown() {
        assertEquals("Living Room TV", Hero.deviceName("Living Room TV", "192.168.43.12"));
    }

    @Test
    public void anAddressIsNoName() {
        assertNull(Hero.deviceName(null, "192.168.43.12"));
        assertNull(Hero.deviceName("", "192.168.43.12"));
        assertNull(Hero.deviceName("192.168.43.12", "192.168.43.12"));
        assertNull(Hero.deviceName("10.0.0.7", null));
    }

    @Test
    public void segmentsMapToDensityLevels() {
        for (int i = 0; i < Hero.SEGMENT_LEVELS.length; i++) {
            assertEquals(i, Hero.segment(Hero.SEGMENT_LEVELS[i]));
        }
        assertEquals(2, Hero.segment(Density.DEFAULT_LEVEL));
        assertEquals(2, Hero.segment(42));
    }
}
