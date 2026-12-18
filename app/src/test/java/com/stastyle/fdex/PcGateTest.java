package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.security.SecureRandom;

public class PcGateTest {

    private static String wrong(String pin) {
        return pin.equals("000000") ? "000001" : "000000";
    }

    @Test
    public void thePinHasSixDigitsAndShowsInTwoGroups() {
        PcGate g = new PcGate(new SecureRandom());
        assertTrue(g.pin().matches("\\d{6}"));
        assertEquals(g.pin().substring(0, 3) + " " + g.pin().substring(3), g.shownPin());
    }

    @Test
    public void aRightPinIsSpent() {
        PcGate g = new PcGate(new SecureRandom());
        String pin = g.pin();
        assertEquals(PcGate.Result.OK, g.check(pin.substring(0, 3) + " " + pin.substring(3)));
        assertNotEquals(pin, g.pin());
        assertEquals(PcGate.Result.WRONG, g.check(pin));
    }

    @Test
    public void locksAfterFiveWrongTries() {
        PcGate g = new PcGate(new SecureRandom());
        String pin = g.pin();
        for (int i = 1; i < PcGate.MAX_WRONG; i++) {
            assertEquals(PcGate.Result.WRONG, g.check(wrong(pin)));
            assertEquals(PcGate.MAX_WRONG - i, g.left());
        }
        assertEquals(PcGate.Result.LOCKED, g.check(wrong(pin)));
        assertTrue(g.locked());
        assertEquals(PcGate.Result.LOCKED, g.check(pin));  // even the right one now
    }

    @Test
    public void aRightPinResetsTheCount() {
        PcGate g = new PcGate(new SecureRandom());
        for (int i = 0; i < PcGate.MAX_WRONG - 1; i++) g.check(wrong(g.pin()));
        assertEquals(PcGate.Result.OK, g.check(g.pin()));
        assertEquals(PcGate.MAX_WRONG, g.left());
    }

    @Test
    public void emptyAndNullPinsAreWrong() {
        PcGate g = new PcGate(new SecureRandom());
        assertEquals(PcGate.Result.WRONG, g.check(null));
        assertEquals(PcGate.Result.WRONG, g.check(""));
    }

    @Test
    public void tokensBelongToOneComputerAndOneRun() {
        PcGate g = new PcGate(new SecureRandom());
        String t = g.issue("192.168.1.7");
        assertTrue(t.matches("[0-9a-f]{48}"));
        assertTrue(g.valid(t, "192.168.1.7"));
        assertFalse(g.valid(t, "192.168.1.8"));
        assertFalse(g.valid(t.substring(1), "192.168.1.7"));
        assertFalse(g.valid(null, "192.168.1.7"));
        g.forgetAll();
        assertFalse(g.valid(t, "192.168.1.7"));
    }

    @Test
    public void forgetDropsOneComputersTokens() {
        PcGate g = new PcGate(new SecureRandom());
        String a = g.issue("192.168.1.7"), b = g.issue("192.168.1.7"), c = g.issue("192.168.1.8");
        g.forget("192.168.1.7");
        assertFalse(g.valid(a, "192.168.1.7"));
        assertFalse(g.valid(b, "192.168.1.7"));
        assertTrue(g.valid(c, "192.168.1.8"));
    }

    @Test
    public void renewStartsOverWithOneTokenForTheComputerThatFollows() {
        PcGate g = new PcGate(new SecureRandom());
        String pin = g.pin();
        String old = g.issue("192.168.1.7"), other = g.issue("192.168.1.8");
        for (int i = 0; i < PcGate.MAX_WRONG - 1; i++) g.check(wrong(pin));
        String t = g.renew("192.168.1.7");
        assertNotEquals(pin, g.pin());
        assertEquals(PcGate.MAX_WRONG, g.left());
        assertFalse(g.valid(old, "192.168.1.7"));
        assertFalse(g.valid(other, "192.168.1.8"));
        assertTrue(g.valid(t, "192.168.1.7"));
        assertEquals(null, g.renew(null));
        assertFalse(g.valid(t, "192.168.1.7"));
    }
}
