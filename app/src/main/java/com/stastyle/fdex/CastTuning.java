package com.stastyle.fdex;

import java.util.Locale;

/**
 * Stream settings that can be tried on a given TV without a new build, from the shell property
 * {@code debug.fdex.cast}, read when a cast starts. For example
 * {@code adb shell setprop debug.fdex.cast "fps=60 delay=60 audio=0 log=1"}; whatever is not
 * given keeps its default, and {@code setprop debug.fdex.cast ""} goes back to all defaults.
 */
final class CastTuning {

    static final String PROPERTY = "debug.fdex.cast";
    /**
     * What felt fastest on a Chromecast over the phone's hotspot: Chrome's 400 ms delay is made for
     * the internet, and 60 fps looked smoother but lagged behind the mouse.
     */
    static final CastTuning DEFAULT = new CastTuning(30, 50, 6_000_000, true, false);

    final int fps;
    /** How long after capture the TV shows a frame, in ms. */
    final int delayMs;
    final int bitRate;
    /** False casts without sound even when the user wants it (no lip sync to wait for). */
    final boolean audio;
    /** Asks the receiver for its RTCP event log, which says how early or late frames are shown. */
    final boolean eventLog;

    CastTuning(int fps, int delayMs, int bitRate, boolean audio, boolean eventLog) {
        this.fps = fps;
        this.delayMs = delayMs;
        this.bitRate = bitRate;
        this.audio = audio;
        this.eventLog = eventLog;
    }

    /** Parses {@code key=value} pairs separated by spaces or commas; bad ones are skipped. */
    static CastTuning parse(String s) {
        int fps = DEFAULT.fps, delayMs = DEFAULT.delayMs, bitRate = DEFAULT.bitRate;
        boolean audio = DEFAULT.audio, eventLog = DEFAULT.eventLog;
        for (String pair : s.trim().split("[\\s,]+")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String key = pair.substring(0, eq);
            int value;
            try {
                value = Integer.parseInt(pair.substring(eq + 1));
            } catch (NumberFormatException e) {
                continue;
            }
            switch (key) {
                case "fps": fps = clamp(value, 10, 60); break;
                case "delay": delayMs = clamp(value, 20, 1000); break;
                case "kbps": bitRate = clamp(value, 500, 20_000) * 1000; break;
                case "audio": audio = value != 0; break;
                case "log": eventLog = value != 0; break;
                default: break;
            }
        }
        return new CastTuning(fps, delayMs, bitRate, audio, eventLog);
    }

    /** The property's settings, through Shizuku; the defaults without it. Blocking. */
    static CastTuning read() {
        String s = ShizukuShell.output("getprop", PROPERTY);
        return s == null || s.isEmpty() ? DEFAULT : parse(s);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "fps=%d delay=%d kbps=%d audio=%d log=%d",
                fps, delayMs, bitRate / 1000, audio ? 1 : 0, eventLog ? 1 : 0);
    }
}
