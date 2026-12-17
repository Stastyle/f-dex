package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class PcDragStatsTest {

    @Test
    public void aSteadyDragIsOnTime() {
        PcDragStats s = new PcDragStats();
        s.start(1000);
        // The page's clock is 50 s behind the phone's; the network takes 5 ms.
        for (int i = 0; i < 100; i++) s.move(-49_000 + 1000 + i * 8, 1000 + i * 8 + 5);
        PcDragStats.Drag d = s.end(1800);
        assertEquals(100, d.moves());
        assertEquals(0, d.lateMax(), 1e-9);
        assertEquals(0, d.held());
        assertEquals(0, d.bunched());
        assertEquals(8, d.longestGap(), 1e-9);
        assertEquals(800, d.ms(), 1e-9);
    }

    @Test
    public void heldBackMovesComeLateAndInABunch() {
        PcDragStats s = new PcDragStats();
        s.start(0);
        for (int i = 0; i < 50; i++) s.move(i * 8, i * 8 + 5);
        // Moves 50..59 are held back until the 60th comes, then all arrive within a millisecond.
        for (int i = 50; i < 60; i++) s.move(i * 8, 60 * 8 + 5 + (i - 50) * 0.1);
        for (int i = 60; i < 100; i++) s.move(i * 8, i * 8 + 5 + 1);
        PcDragStats.Drag d = s.end(900);
        assertEquals(100, d.moves());
        assertEquals(80, d.lateMax(), 1e-9);  // move 50: sent at 400, came at 485 instead of 405
        assertEquals(7, d.held());  // moves 50..56 are over 30 ms late
        assertEquals(10, d.bunched());  // 51..59, and 60 right after them
        assertEquals(88, d.longestGap(), 1e-9);  // 397 to 485
    }

    @Test
    public void aClickIsNotADrag() {
        PcDragStats s = new PcDragStats();
        s.start(0);
        s.move(0, 1);
        s.move(8, 9);
        assertNull(s.end(120));
        assertNull(s.end(500));  // not started again
    }

    @Test
    public void movesFromAPageThatDoesNotSayAreLeftOut() {
        PcDragStats s = new PcDragStats();
        s.start(0);
        for (int i = 0; i < 10; i++) s.move(Double.NaN, i * 8);
        assertNull(s.end(400));
        s.move(0, 0);  // not dragging
        s.start(1000);
        for (int i = 0; i < 10; i++) s.move(i * 8, 1000 + i * 8);
        assertEquals(10, s.end(1400).moves());
    }

    @Test
    public void aVeryLongDragKeepsItsFirstMoves() {
        PcDragStats s = new PcDragStats();
        s.start(0);
        for (int i = 0; i < PcDragStats.MAX_MOVES + 100; i++) s.move(i * 8, i * 8);
        assertEquals(PcDragStats.MAX_MOVES, s.end(60_000).moves());
    }
}
