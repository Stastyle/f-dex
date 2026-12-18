package com.stastyle.fdex;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

public class PcPortTest {

    @Test
    public void portsHaveFiveDigitsAndBrowsersOpenThem() {
        Random r = new Random(7);
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < 20_000; i++) {
            int p = PcPort.random(r);
            assertTrue(p >= 10000 && p <= 65535);
            assertFalse(PcPort.blocked(p));
            seen.add(p);
        }
        assertTrue(seen.size() > 1000);  // random, not one port
        assertTrue(PcPort.blocked(10080));
    }

    @Test
    public void skipsABlockedPort() {
        // A Random whose first pick is 10080 (MIN + 80).
        Random r = new Random() {
            private int calls;

            @Override
            public int nextInt(int bound) {
                return calls++ == 0 ? 80 : 81;
            }
        };
        assertTrue(PcPort.random(r) == 10081);
    }

    @Test
    public void movesOnceADayWhenTheComputerIsLeftAlone() {
        long day = PcPort.LIFE_MS, minute = 60_000;
        assertFalse(PcPort.moveNow(day - 1, Long.MAX_VALUE));
        assertTrue(PcPort.moveNow(day, minute));
        assertFalse(PcPort.moveNow(day, minute - 1));       // waits while it is used...
        assertFalse(PcPort.moveNow(day + 59 * minute, 0));
        assertTrue(PcPort.moveNow(day + 60 * minute, 0));   // ...for an hour at most
    }
}
