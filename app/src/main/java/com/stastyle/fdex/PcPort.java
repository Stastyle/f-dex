package com.stastyle.fdex;

import java.util.Random;

/**
 * Where DeX on a computer listens: a random five-digit port, new on every start and again once a
 * day, so the address does not stay the same for long. A computer showing DeX then follows the
 * server to its new port by itself. Pure, so it is unit-tested.
 */
final class PcPort {

    static final int MIN = 10000;
    static final int MAX = 65535;
    /** Browsers refuse these (10080 is Amanda's, on their unsafe list). */
    private static final int[] BLOCKED = {10080};
    /** The server moves to a new port after this long. */
    static final long LIFE_MS = 24 * 60 * 60_000L;
    /** It waits for the computer to be left alone this long first, so it does not move mid-drag... */
    static final long QUIET_MS = 60_000;
    /** ...but no longer than this. */
    static final long LATEST_MS = LIFE_MS + 60 * 60_000L;

    private PcPort() {
    }

    /** A random port from {@link #MIN} to {@link #MAX} that browsers open. */
    static int random(Random random) {
        while (true) {
            int port = MIN + random.nextInt(MAX - MIN + 1);
            if (!blocked(port)) return port;
        }
    }

    static boolean blocked(int port) {
        for (int b : BLOCKED) {
            if (b == port) return true;
        }
        return false;
    }

    /**
     * Whether a server listening for {@code ageMs}, whose computer (if any) has not touched DeX
     * for {@code quietMs}, moves to a new port now.
     */
    static boolean moveNow(long ageMs, long quietMs) {
        return ageMs >= LATEST_MS || ageMs >= LIFE_MS && quietMs >= QUIET_MS;
    }
}
