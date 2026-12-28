package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class PcPageStatsTest {

    @Test
    public void aSlowPageInOneLine() throws Exception {
        JSONObject m = new JSONObject("{\"t\":\"stats\",\"video\":\"worker\",\"frames\":1800,\"drawn\":1790,"
                + "\"skips\":2,\"lost\":9,\"keyWait\":140,\"queue\":31,\"draw\":12.34,\"long\":3,\"longest\":281}");
        assertEquals("page: video in a worker, 1800 frames, 1790 drawn, 2 skipped to a key frame,"
                + " 9 not shown waiting for one, longest wait 140 ms, decode queue up to 31,"
                + " slowest drawing 12.3 ms; 3 long tasks, longest 281 ms", PcPageStats.line(m));
    }

    @Test
    public void theFirstSaysTheBrowser() throws Exception {
        JSONObject m = new JSONObject("{\"video\":\"page\",\"browser\":\"Mozilla/5.0 Chrome/143\"}");
        assertEquals("page: video on the page, 0 frames, 0 drawn, 0 skipped to a key frame,"
                + " 0 not shown waiting for one, longest wait 0 ms, decode queue up to 0,"
                + " slowest drawing 0.0 ms; 0 long tasks, longest 0 ms; Mozilla/5.0 Chrome/143", PcPageStats.line(m));
    }

    @Test
    public void nothingBreaksTheLog() throws Exception {
        JSONObject m = new JSONObject();
        m.put("frames", -5);
        m.put("long", 1e12);
        m.put("draw", -1);
        m.put("browser", "a\nb\rc" + "x".repeat(500));
        String line = PcPageStats.line(m);
        assertTrue(line.contains(" 0 frames"));
        assertTrue(line.contains(Integer.MAX_VALUE + " long tasks"));
        assertTrue(line.contains("slowest drawing 0.0 ms"));
        assertFalse(line.contains("\n"));
        assertFalse(line.contains("\r"));
        assertTrue(line.endsWith("; a b c" + "x".repeat(PcPageStats.MAX_BROWSER - 5)));
    }
}
