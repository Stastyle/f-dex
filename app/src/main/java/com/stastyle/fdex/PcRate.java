package com.stastyle.fdex;

/**
 * The computer's video bit rate, following its network: down by 30% when frames had to be
 * dropped, then back up by 10% a step while none are, to the window's own rate. Not thread-safe
 * (one session's sender owns it); pure, so it is unit-tested.
 */
final class PcRate {

    /** No change more often than this, so the encoder's new rate shows before the next. */
    static final long STEP_MS = 1500;
    /** Up again only after this long without a drop. */
    static final long CALM_MS = 3000;

    private int target;
    private int rate;
    private long changedAt;
    private long droppedAt = Long.MIN_VALUE / 2;

    PcRate(int target, long nowMs) {
        this.target = target;
        this.rate = target;
        this.changedAt = nowMs;
    }

    int rate() {
        return rate;
    }

    /** A new window size: a new target, and the rate it starts at (never above the old one's share). */
    void retarget(int newTarget) {
        rate = Math.min(newTarget, Math.max(PcView.MIN_BIT_RATE, (int) ((long) rate * newTarget / Math.max(1, target))));
        target = newTarget;
    }

    /** Frames were dropped; the new rate to set, or 0 if it stays. */
    int dropped(long nowMs) {
        droppedAt = nowMs;
        if (nowMs - changedAt < STEP_MS || rate <= PcView.MIN_BIT_RATE) return 0;
        rate = Math.max(PcView.MIN_BIT_RATE, rate * 7 / 10);
        changedAt = nowMs;
        return rate;
    }

    /** Called now and then; the new rate to set, or 0 if it stays. */
    int tick(long nowMs) {
        if (rate >= target || nowMs - droppedAt < CALM_MS || nowMs - changedAt < STEP_MS) return 0;
        rate = Math.min(target, rate + Math.max(rate / 10, 250_000));
        changedAt = nowMs;
        return rate;
    }
}
