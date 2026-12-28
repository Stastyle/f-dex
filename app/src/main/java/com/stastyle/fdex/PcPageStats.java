package com.stastyle.fdex;

import org.json.JSONObject;

import java.util.Locale;

/**
 * The page's word on how it keeps up ({@code "stats"}), as a line in pc.log: where it draws the
 * video, the frames it got, drew and skipped, how long it waited for a key frame, its slowest
 * drawing, and how long its busiest moments held up the mouse. It tells a slow computer or browser from a slow network. Pure, so
 * it is unit-tested.
 */
final class PcPageStats {

    /** The page says it at most every 30 s; more often than this is not logged. */
    static final long MIN_GAP_MS = 10_000;
    /** Of the browser's name, at most this much goes in the log. */
    static final int MAX_BROWSER = 160;

    private PcPageStats() {
    }

    static String line(JSONObject m) {
        String video = "worker".equals(m.optString("video")) ? "in a worker" : "on the page";
        String s = String.format(Locale.US,
                "page: video %s, %d frames, %d drawn, %d skipped to a key frame, %d not shown waiting for one,"
                        + " longest wait %d ms, decode queue up to %d, slowest drawing %.1f ms;"
                        + " %d long tasks, longest %d ms",
                video, count(m, "frames"), count(m, "drawn"), count(m, "skips"), count(m, "lost"),
                count(m, "keyWait"), count(m, "queue"), Math.max(0, Math.min(m.optDouble("draw", 0), 1e6)),
                count(m, "long"), count(m, "longest"));
        String browser = m.optString("browser", "");
        if (!browser.isEmpty()) s += "; " + printable(browser);
        return s;
    }

    private static int count(JSONObject m, String name) {
        long v = m.optLong(name, 0);
        return (int) Math.max(0, Math.min(v, Integer.MAX_VALUE));
    }

    /** At most MAX_BROWSER characters, nothing that would break the log's lines. */
    private static String printable(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && b.length() < MAX_BROWSER; i++) {
            char c = s.charAt(i);
            b.append(c < ' ' || c == 0x7f ? ' ' : c);
        }
        return b.toString();
    }
}
