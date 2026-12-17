package com.stastyle.fdex;

import java.util.Arrays;
import java.util.Locale;

/**
 * How a drag's mouse moves (a button held down) reach the phone, against when the page sent
 * them: the Wi-Fi holding some back, then handing them over in a bunch, shows in DeX as a
 * stuttering drag. A move's lateness is how much longer it took than the drag's quickest one
 * (the two clocks differ, but only by a constant over a few seconds). Not thread-safe (under the
 * session's input lock); pure, so it is unit-tested.
 */
final class PcDragStats {

    /** Shorter drags (a click, a double click) are not told. */
    static final double MIN_MS = 300;
    /** A move this much later than the quickest one was held back. */
    static final double LATE_MS = 30;
    /** Moves the page sent at least this far apart... */
    static final double SPACED_MS = 6;
    /** ...that come closer together than this came in a bunch. */
    static final double BUNCH_MS = 2;
    /** Moves kept per drag: half a minute at the page's rate; later ones are not counted. */
    static final int MAX_MOVES = 4096;

    /** What a drag was like; times in ms. */
    record Drag(double ms, int moves, double lateP50, double lateP95, double lateMax, int held, int bunched,
                double longestGap) {
        @Override
        public String toString() {
            return String.format(Locale.US,
                    "drag %.1f s: %d moves, late p50 %.0f p95 %.0f max %.0f ms, %d over %.0f ms, %d bunched,"
                            + " longest gap %.0f ms",
                    ms / 1000, moves, lateP50, lateP95, lateMax, held, LATE_MS, bunched, longestGap);
        }
    }

    private final double[] sent = new double[MAX_MOVES];
    private final double[] came = new double[MAX_MOVES];
    private int moves;
    private boolean on;
    private double startedAt;

    /** The first button went down at {@code nowMs} (the phone's clock). */
    void start(double nowMs) {
        on = true;
        moves = 0;
        startedAt = nowMs;
    }

    /** A move the page sent at {@code sentMs} (its clock; NaN from a page that does not say) came at {@code nowMs}. */
    void move(double sentMs, double nowMs) {
        if (!on || moves == MAX_MOVES || Double.isNaN(sentMs)) return;
        sent[moves] = sentMs;
        came[moves] = nowMs;
        moves++;
    }

    /** The last button went up at {@code nowMs}: the drag, or null for a click or one too short to tell. */
    Drag end(double nowMs) {
        if (!on) return null;
        on = false;
        double ms = nowMs - startedAt;
        if (ms < MIN_MS || moves < 2) return null;
        double quickest = Double.MAX_VALUE;
        for (int i = 0; i < moves; i++) quickest = Math.min(quickest, came[i] - sent[i]);
        double[] late = new double[moves];
        int held = 0, bunched = 0;
        double longestGap = 0;
        for (int i = 0; i < moves; i++) {
            late[i] = came[i] - sent[i] - quickest;
            if (late[i] > LATE_MS) held++;
            if (i == 0) continue;
            double gap = came[i] - came[i - 1];
            longestGap = Math.max(longestGap, gap);
            if (sent[i] - sent[i - 1] >= SPACED_MS && gap < BUNCH_MS) bunched++;
        }
        Arrays.sort(late);
        return new Drag(ms, moves, late[moves / 2], late[Math.min(moves - 1, moves * 95 / 100)], late[moves - 1],
                held, bunched, longestGap);
    }
}
