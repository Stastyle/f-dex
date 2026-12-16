package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

public class PcHttpTest {

    private static final String ORIGIN = "Origin: https://192.168.1.20:8443\r\n";
    private static final String UPGRADE = "GET /ws HTTP/1.1\r\n"
            + "Host: 192.168.1.20:8443\r\n"
            + "Upgrade: websocket\r\n"
            + "Connection: keep-alive, Upgrade\r\n"
            + ORIGIN
            + "Sec-WebSocket-Version: 13\r\n"
            + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n";

    private static PcHttp.Request read(String s) throws IOException {
        return PcHttp.read(new ByteArrayInputStream(s.getBytes(StandardCharsets.ISO_8859_1)));
    }

    @Test
    public void readsARequestHead() throws IOException {
        PcHttp.Request r = read("GET /app.js HTTP/1.1\r\nHost: 10.0.0.5:8443\r\nConnection: close\r\n\r\nrest");
        assertEquals("GET", r.method());
        assertEquals("/app.js", r.path());
        assertEquals("10.0.0.5:8443", r.header("HOST"));
        assertFalse(r.keepAlive());
    }

    @Test
    public void nothingBeforeTheConnectionClosesIsNull() throws IOException {
        assertNull(read(""));
    }

    @Test(expected = IOException.class)
    public void refusesAnEndlessHead() throws IOException {
        read("GET / HTTP/1.1\r\nX: " + "a".repeat(PcHttp.MAX_HEAD) + "\r\n\r\n");
    }

    @Test(expected = IOException.class)
    public void refusesABadRequestLine() throws IOException {
        read("HELLO\r\n\r\n");
    }

    @Test
    public void knowsAWebSocketUpgradeFromItsOwnPage() throws IOException {
        PcHttp.Request r = read(UPGRADE);
        assertTrue(PcHttp.isUpgrade(r));
        assertTrue(PcHttp.sameOrigin(r));
        String reply = new String(PcHttp.upgrade(r), StandardCharsets.ISO_8859_1);
        assertTrue(reply.startsWith("HTTP/1.1 101 Switching Protocols\r\n"));
        assertTrue(reply.contains("Sec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo=\r\n"));
        assertTrue(reply.endsWith("\r\n\r\n"));
    }

    @Test
    public void refusesAnotherSitesPage() throws IOException {
        assertFalse(PcHttp.sameOrigin(read(UPGRADE.replace(ORIGIN, "Origin: https://evil.example\r\n"))));
        assertFalse(PcHttp.sameOrigin(read(UPGRADE.replace(ORIGIN, "Origin: http://192.168.1.20:8443\r\n"))));
        assertFalse(PcHttp.sameOrigin(read(UPGRADE.replace(ORIGIN, ""))));
        assertFalse(PcHttp.sameOrigin(read(UPGRADE.replace("Host: 192.168.1.20:8443", "Host: a b"))));
    }

    @Test
    public void aPlainGetIsNoUpgrade() throws IOException {
        assertFalse(PcHttp.isUpgrade(read("GET / HTTP/1.1\r\nHost: x\r\n\r\n")));
        assertFalse(PcHttp.isUpgrade(read(UPGRADE.replace("Sec-WebSocket-Version: 13", "Sec-WebSocket-Version: 8"))));
    }

    @Test
    public void writesAResponseWithItsLength() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "text/plain");
        String r = new String(PcHttp.response(200, "OK", h, "hi".getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
        assertEquals("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 2\r\n\r\nhi", r);
    }

    @Test
    public void pageHeadersLockThePageDown() {
        Map<String, String> h = PcHttp.pageHeaders(PcHttp.contentType("index.html"), "10.0.0.5:8443");
        assertEquals("text/html; charset=utf-8", h.get("Content-Type"));
        assertEquals("DENY", h.get("X-Frame-Options"));
        assertTrue(h.get("Content-Security-Policy").contains("connect-src 'self' wss://10.0.0.5:8443"));
        assertTrue(h.get("Content-Security-Policy").contains("frame-ancestors 'none'"));
    }
}
