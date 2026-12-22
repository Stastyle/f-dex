package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HeroTest {

    private static Hero.Mode mode(DexController.State dex, boolean onTv, CastController.State cast) {
        return Hero.mode(dex, onTv ? DexController.Where.TV : DexController.Where.PHONE, cast,
                PcController.State.OFF, false);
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
    public void idleHasNoSessionButtons() {
        assertEquals(Hero.Action.NONE, Hero.primary(Hero.Mode.IDLE));
        assertEquals(Hero.Action.NONE, Hero.secondary(Hero.Mode.IDLE));
        assertEquals(Hero.Action.NONE, Hero.third(Hero.Mode.IDLE));
        assertEquals(Hero.Action.NONE, Hero.end(Hero.Mode.IDLE));
        assertNull(Hero.place(Hero.Mode.IDLE));
        assertFalse(Hero.connected(Hero.Mode.IDLE));
    }

    @Test
    public void dexOnThePhoneCanReturnMoveOrEnd() {
        assertEquals(Hero.Action.OPEN_DEX, Hero.primary(Hero.Mode.DEX_ON_PHONE));
        assertEquals(Hero.Action.CAST, Hero.secondary(Hero.Mode.DEX_ON_PHONE));
        assertEquals(Hero.Action.PC_START, Hero.third(Hero.Mode.DEX_ON_PHONE));
        assertEquals(Hero.Action.STOP_DEX, Hero.end(Hero.Mode.DEX_ON_PHONE));
        assertEquals(Hero.Place.PHONE, Hero.place(Hero.Mode.DEX_ON_PHONE));
        assertTrue(Hero.connected(Hero.Mode.DEX_ON_PHONE));
    }

    @Test
    public void startingDexCanOnlyBeCancelled() {
        assertEquals(Hero.Action.NONE, Hero.primary(Hero.Mode.DEX_STARTING));
        assertEquals(Hero.Action.NONE, Hero.secondary(Hero.Mode.DEX_STARTING));
        assertEquals(Hero.Action.NONE, Hero.third(Hero.Mode.DEX_STARTING));
        assertEquals(Hero.Action.STOP_DEX, Hero.end(Hero.Mode.DEX_STARTING));
        assertEquals(Hero.Place.PHONE, Hero.place(Hero.Mode.DEX_STARTING));
        assertFalse(Hero.connected(Hero.Mode.DEX_STARTING));
    }

    @Test
    public void castingOffersTheTouchpadOnlyForDex() {
        assertEquals(Hero.Action.TOUCHPAD, Hero.primary(Hero.Mode.DEX_ON_TV));
        assertEquals(Hero.Action.NONE, Hero.primary(Hero.Mode.MIRRORING));
        assertEquals(Hero.Action.NONE, Hero.primary(Hero.Mode.CONNECTING));
        for (Hero.Mode m : new Hero.Mode[]{Hero.Mode.CONNECTING, Hero.Mode.DEX_ON_TV, Hero.Mode.MIRRORING}) {
            assertEquals(Hero.Action.NONE, Hero.secondary(m));
            assertEquals(Hero.Action.NONE, Hero.third(m));
            assertEquals(Hero.Action.STOP_CAST, Hero.end(m));
            assertEquals(Hero.Place.TV, Hero.place(m));
            assertTrue(Hero.casting(m));
        }
    }

    @Test
    public void connectingIsNotConnected() {
        assertFalse(Hero.connected(Hero.Mode.CONNECTING));
        assertTrue(Hero.connected(Hero.Mode.DEX_ON_TV));
        assertTrue(Hero.connected(Hero.Mode.MIRRORING));
        assertFalse(Hero.connected(Hero.Mode.PC_WAITING));
        assertFalse(Hero.connected(Hero.Mode.PC_ASKING));
        assertTrue(Hero.connected(Hero.Mode.DEX_ON_PC));
        assertTrue(Hero.connected(Hero.Mode.DEX_ON_CAR));
    }

    @Test
    public void everySessionCanBeEnded() {
        for (Hero.Mode m : Hero.Mode.values()) {
            if (m == Hero.Mode.IDLE) continue;
            assertTrue(m.name(), Hero.end(m) != Hero.Action.NONE);
            assertTrue(m.name(), Hero.place(m) != null);
        }
    }

    @Test
    public void lostConnectionsAreDisconnections() {
        assertTrue(Hero.disconnected(CastController.ENDED_BY_TV));
        assertTrue(Hero.disconnected(CastController.CONNECTION_LOST + ": reset"));
        assertTrue(Hero.disconnected(CastController.DEX_ENDED));
        assertTrue(Hero.disconnected(PcController.IDLE));
        assertFalse(Hero.disconnected(CastController.CONNECT_FAILED + ": timeout"));
        assertFalse(Hero.disconnected(CastController.REJECTED));
        assertFalse(Hero.disconnected(PcController.SERVER_FAILED));
        assertFalse(Hero.disconnected(ShizukuLink.UNAVAILABLE));
        assertFalse(Hero.disconnected(null));
    }

    @Test
    public void aComputerComesFirst() {
        for (CastController.State cast : CastController.State.values()) {
            assertEquals(Hero.Mode.PC_WAITING, Hero.mode(DexController.State.ON, DexController.Where.PHONE, cast, PcController.State.WAITING, false));
            assertEquals(Hero.Mode.PC_ASKING, Hero.mode(DexController.State.OFF, DexController.Where.PHONE, cast, PcController.State.WAITING, true));
            assertEquals(Hero.Mode.DEX_ON_PC, Hero.mode(DexController.State.CONNECTING, DexController.Where.PC, cast, PcController.State.ON, false));
        }
    }

    @Test
    public void aComputerIsOfferedOnlyToMoveDexFromThePhone() {
        for (Hero.Mode m : Hero.Mode.values()) {
            assertEquals(m.name(), m == Hero.Mode.DEX_ON_PHONE ? Hero.Action.PC_START : Hero.Action.NONE, Hero.third(m));
        }
    }

    @Test
    public void theServerCanAlwaysBeStopped() {
        assertEquals(Hero.Action.NONE, Hero.primary(Hero.Mode.PC_WAITING));
        assertEquals(Hero.Action.NONE, Hero.secondary(Hero.Mode.PC_WAITING));
        assertEquals(Hero.Action.NONE, Hero.primary(Hero.Mode.DEX_ON_PC));
        assertEquals(Hero.Action.NONE, Hero.secondary(Hero.Mode.DEX_ON_PC));
        for (Hero.Mode m : new Hero.Mode[]{Hero.Mode.PC_WAITING, Hero.Mode.PC_ASKING, Hero.Mode.DEX_ON_PC}) {
            assertEquals(Hero.Action.STOP_PC, Hero.end(m));
            assertEquals(Hero.Place.PC, Hero.place(m));
            assertTrue(Hero.pc(m));
            assertFalse(Hero.casting(m));
        }
    }

    @Test
    public void aComputerAskingIsAnswered() {
        assertEquals(Hero.Action.PC_ALLOW, Hero.primary(Hero.Mode.PC_ASKING));
        assertEquals(Hero.Action.PC_DENY, Hero.secondary(Hero.Mode.PC_ASKING));
        assertEquals(Hero.Action.NONE, Hero.third(Hero.Mode.PC_ASKING));
    }

    @Test
    public void dexInTheCarCanBeEnded() {
        assertEquals(Hero.Mode.DEX_ON_CAR, Hero.mode(DexController.State.ON, DexController.Where.CAR,
                CastController.State.OFF, PcController.State.OFF, false));
        assertEquals(Hero.Mode.DEX_STARTING, Hero.mode(DexController.State.CONNECTING, DexController.Where.CAR,
                CastController.State.OFF, PcController.State.OFF, false));
        assertEquals(Hero.Action.NONE, Hero.primary(Hero.Mode.DEX_ON_CAR));
        assertEquals(Hero.Action.NONE, Hero.secondary(Hero.Mode.DEX_ON_CAR));
        assertEquals(Hero.Action.STOP_DEX, Hero.end(Hero.Mode.DEX_ON_CAR));
        assertEquals(Hero.Place.OTHER, Hero.place(Hero.Mode.DEX_ON_CAR));
        assertFalse(Hero.casting(Hero.Mode.DEX_ON_CAR));
        assertFalse(Hero.pc(Hero.Mode.DEX_ON_CAR));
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
