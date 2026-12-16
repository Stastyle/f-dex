package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PcRateTest {

    @Test
    public void downOnDropsNotTooOften() {
        PcRate r = new PcRate(10_000_000, 0);
        assertEquals(0, r.dropped(100));  // too soon after the start
        assertEquals(7_000_000, r.dropped(2000));
        assertEquals(0, r.dropped(2500));  // too soon after the last change
        assertEquals(4_900_000, r.dropped(4000));
    }

    @Test
    public void neverBelowTheFloor() {
        PcRate r = new PcRate(2_500_000, 0);
        assertEquals(PcView.MIN_BIT_RATE, r.dropped(2000));
        assertEquals(0, r.dropped(4000));
        assertEquals(PcView.MIN_BIT_RATE, r.rate());
    }

    @Test
    public void backUpOnceCalmToTheTarget() {
        PcRate r = new PcRate(10_000_000, 0);
        r.dropped(2000);
        assertEquals(0, r.tick(4000));  // not calm yet
        assertEquals(7_700_000, r.tick(5000));
        assertEquals(0, r.tick(6000));  // too soon after the last change
        int last = 0;
        for (long t = 7000; t < 60_000; t += 1500) {
            int n = r.tick(t);
            if (n != 0) last = n;
        }
        assertEquals(10_000_000, last);
        assertEquals(0, r.tick(100_000));
    }

    @Test
    public void aNewWindowSizeKeepsTheShareOfTheTarget() {
        PcRate r = new PcRate(10_000_000, 0);
        r.dropped(2000);  // 7 Mbps, 70%
        r.retarget(20_000_000);
        assertEquals(14_000_000, r.rate());
        r.retarget(4_000_000);
        assertEquals(2_800_000, r.rate());
    }
}
